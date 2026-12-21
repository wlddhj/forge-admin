package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.BotQueue.Claim;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.schedule.ScheduleSource;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.BotTemplate;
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
    private final BotMcpGateway github;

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
            if (BotAccess.project(claim.bot())) {
                project(claim);
                return;
            }
            access.asOwner(claim.bot(), claim.scheduled(), template -> {
                inspect(claim, template);
                return true;
            });
        } catch (BusinessException denied) {
            if (BotAccess.project(claim.bot())) {
                // 单次超时、额度不足和外部故障保留后续调度，不将上游异常原文写入执行历史。
                var reason = switch (denied.getCode()) {
                    case 408 -> "巡检已超时或跨日，请核对本次用量后重试";
                    case 429 -> "MCP 当日额度不足或租户限流，请核对服务身份用量";
                    case 502 -> "GitHub 查询未完成，未生成结果，请核对 MCP 调用记录";
                    default -> null;
                };
                if (reason != null) {
                    queue.complete(claim, null, reason, false, null);
                    return;
                }
            }
            // 权限、模板、身份或租户失效后停止周期触发，不在记录里写入鉴权异常原文。
            String message = BotAccess.project(claim.bot())
                    ? "项目巡检已停止，请核对负责人权限、服务身份版本和 GitHub 仓库授权"
                    : "岗位或执行身份不可用，请核对租户、账号、Agent 与工具权限";
            queue.complete(claim, null, message, true, null);
        } catch (RuntimeException failure) {
            log.warn("岗位执行异常 executionId={} type={}", claim.execution().getId(), failure.getClass().getSimpleName());
            queue.complete(claim, null, "巡检未完成，请核对运行后重试", false, null);
        }
    }

    /** 先按固定模板采样，全部成功后才启动无工具的业务 Agent。费用通过启动回调关联原岗位及尝试。 */
    private void project(Claim claim) {
        var bot = claim.bot();
        var row = claim.execution();
        var agent = access.project();
        Runnable guard = () -> AgentApprovalQueue.withTenant(bot.getTenantId(), () ->
                access.asOperator(bot, claim.scheduled(), () -> {
                    var latest = queue.running(bot, row.getId());
                    if (!clock.now().toLocalDate().equals(latest.getBudgetDay())) {
                        throw new BusinessException(408, "巡检已跨日");
                    }
                    return true;
                }));
        var snapshot = github.patrol(row, guard);
        var sampled = clock.now();
        guard.run();
        var input = new GitHubProjectAgent.Inspection(new RunGuard(runId -> queue.started(claim, runId), guard), snapshot);
        // 业务运行以负责人归档，模型既没有 MCP 工具，也没有个人记忆或对话上下文。
        var result = access.asOperator(bot, claim.scheduled(), () ->
                runtime.runOn(agent, row.getId().toString(), () -> input));
        guard.run();
        if (result.status() == AgentOutcome.Status.SUCCEEDED) {
            queue.complete(claim, agent.draft(snapshot, result.value(), row.getWindowTime(), sampled),
                    "GitHub 项目巡检已完成，仅本人可查看", false, null);
        } else {
            String message = result.failureCode() == null ? "项目抽样结论未通过核验" : result.failureCode().message();
            queue.complete(claim, null, message, false, null);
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
                queue.complete(claim, template.draft(result), "汇报草稿已生成", false, template.reportMetric(result));
            } else {
                String message = result.failureCode() == null ? "巡检未通过核验" : result.failureCode().message();
                queue.complete(claim, null, message, false, null);
            }
            return true;
        });
    }
}
