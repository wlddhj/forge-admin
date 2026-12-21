package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.BotQueue.Claim;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.agent.schedule.ScheduleSource;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/** 沿用 Agent 的数据库排队和有界任务池。扫描不携带系统用户，调用模型前已释放所有业务锁。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BotWorker implements ScheduleSource {
    private final AiBotMapper bots;
    private final AiBotExecutionMapper records;
    private final BotSchedule clock;
    private final BotQueue queue;
    private final BotAccess access;
    private final AgentRuntime runtime;
    private final BotMcpGateway gateway;

    /** 周期和静默仅由岗位决定，登记与推进窗口在同一事务完成。 */
    @Override
    public void registerDue() {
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
    }

    @Override
    public List<Route> pending() {
        var now = clock.now();
        return records.pending(now).stream()
                .map(row -> Route.candidate(row.getBotId(), row, now)).toList();
    }

    @Override
    public void process(Route route) {
        Claim claim = queue.claim(route);
        if (claim != null) run(claim);
    }

    private void run(Claim claim) {
        try {
            execute(claim.executor(), new BotAttempt(claim, queue, access, clock, gateway));
        } catch (BusinessException denied) {
            var message = claim.executor().transientFailure(denied.getCode());
            // 只有策略明确识别的单次故障保留周期。权限、模板、身份或租户失效时暂停。
            queue.complete(claim, null, message == null
                    ? "岗位或执行身份不可用，请核对租户、账号、Agent 与工具权限" : message, message == null, null);
        } catch (RuntimeException failure) {
            log.warn("岗位执行异常 executionId={} type={}", claim.execution().getId(), failure.getClass().getSimpleName());
            queue.complete(claim, null, "巡检未完成，请核对运行后重试", false, null);
        }
    }

    /** 业务运行按负责人归档。采样后、每次模型请求前及写回前均重新鉴权，拒绝已取消或迟到的结果。 */
    private <I, R> void execute(BotExecutor<I, R> executor, BotAttempt attempt) {
        var claim = attempt.claim();
        var template = executor.template();
        I input = executor.prepare(attempt);
        var result = attempt.authorized(() ->
                runtime.runOn(template, claim.execution().getId().toString(), () -> input));
        attempt.authorized(() -> {
            if (result.status() == AgentOutcome.Status.SUCCEEDED) {
                var capabilities = executor.capabilities();
                queue.complete(claim, template.draft(input, result),
                        capabilities.reportable() ? "汇报草稿已生成" : "巡检已完成，仅本人可查看",
                        false, capabilities.metricLabel() == null ? null : template.reportMetric(result));
            } else {
                String message = result.failureCode() == null ? "巡检未通过核验" : result.failureCode().message();
                queue.complete(claim, null, message, false, null);
            }
            return true;
        });
    }
}
