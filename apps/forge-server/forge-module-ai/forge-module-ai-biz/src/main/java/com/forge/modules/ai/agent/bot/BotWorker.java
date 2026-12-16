package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.BotQueue.Claim;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** 沿用 Agent 的数据库排队和有界任务池。扫描不携带系统用户，调用模型前已释放所有业务锁。 */
@Slf4j
@Component
public class BotWorker {
    private final AiBotMapper bots;
    private final AiBotExecutionMapper records;
    private final BotSchedule clock;
    private final BotQueue queue;
    private final BotAccess access;
    private final AgentRuntime runtime;
    private final Executor executor;

    public BotWorker(AiBotMapper bots, AiBotExecutionMapper records, BotSchedule clock, BotQueue queue,
                     BotAccess access, AgentRuntime runtime, @Qualifier("agentTaskExecutor") Executor executor) {
        this.bots = bots;
        this.records = records;
        this.clock = clock;
        this.queue = queue;
        this.access = access;
        this.runtime = runtime;
        this.executor = executor;
    }

    /** 多节点可以同时扫描，窗口唯一约束及行锁在各自租户内裁决。池满时不提前领取任务。 */
    @Scheduled(fixedDelayString = "${forge.ai.agent.bot-poll-ms:5000}", initialDelay = 15000)
    public void poll() {
        for (var bot : bots.due(clock.now())) {
            try {
                AgentApprovalQueue.withTenant(bot.getTenantId(), () -> {
                    queue.tick(bot.getId(), bot.getTenantId());
                    return null;
                });
            } catch (RuntimeException failure) {
                log.warn("巡检窗口登记失败 botId={} type={}", bot.getId(), failure.getClass().getSimpleName());
            }
        }
        for (var row : records.pending(clock.now())) {
            try {
                executor.execute(() -> process(row));
            } catch (RejectedExecutionException busy) {
                break;
            }
        }
    }

    private void process(AiBotExecution route) {
        try {
            AgentApprovalQueue.withTenant(route.getTenantId(), () -> {
                Claim claim = queue.claim(route);
                if (claim != null) run(claim);
                return null;
            });
        } catch (RuntimeException failure) {
            // 数据库暂不可用时保留原记录，由下一轮在截止后标记失败，不重放已领取尝试。
            log.warn("巡检领取或收尾异常 executionId={} type={}", route.getId(), failure.getClass().getSimpleName());
        }
    }

    private void run(Claim claim) {
        try {
            access.asOwner(claim.bot(), claim.scheduled(), template -> {
                inspect(claim, template);
                return true;
            });
        } catch (BusinessException denied) {
            // 权限、模板、身份或租户失效后停止周期触发，不在记录里写入鉴权异常原文。
            queue.complete(claim, null, "岗位或执行身份不可用，请核对租户、账号、Agent 与工具权限", true);
        } catch (RuntimeException failure) {
            log.warn("岗位执行异常 executionId={} type={}", claim.execution().getId(), failure.getClass().getSimpleName());
            queue.complete(claim, null, "巡检未完成，请核对运行后重试", false);
        }
    }

    private <R> void inspect(Claim claim, BotTemplate<R> template) {
        var bot = claim.bot();
        var row = claim.execution();
        // 决策可能运行于另一线程。恢复租户、重新鉴权后再查状态，避免撤权后仍把证据传给下一轮模型。
        var guard = new RunGuard(runId -> queue.started(claim, runId), () ->
                AgentApprovalQueue.withTenant(bot.getTenantId(), () ->
                        access.asOwner(bot, claim.scheduled(), current -> queue.running(bot, row.getId()))));
        var input = new BotTemplate.Access(guard, () ->
                access.asOwner(bot, claim.scheduled(), current -> {
                    // 工具在编排线程执行。只接受同一模板声明的只读工具，并再次读取取消状态。
                    queue.running(bot, row.getId());
                    if (current != template) {
                        throw new BusinessException(403, "本次巡检工具已不可用");
                    }
                    return current.sourceTool().read();
                }));
        var result = runtime.runOn(template, row.getId().toString(), () -> input);
        // 结果写回前再次验权。已撤权、取消或迟到的结果不能成为可读草稿。
        access.asOwner(bot, claim.scheduled(), current -> {
            if (result.status() == AgentOutcome.Status.SUCCEEDED) {
                queue.complete(claim, template.draft(result), "汇报草稿已生成，未发送", false);
            } else {
                String message = result.failureCode() == null ? "巡检未通过核验" : result.failureCode().message();
                queue.complete(claim, null, message, false);
            }
            return true;
        });
    }
}
