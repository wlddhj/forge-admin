package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;

import java.util.function.Supplier;

/**
 * 一次领取的运行边界。仅向本次尝试传入执行网关，注册模板时无需构建 MCP 调用链。
 * 模型和工具可以在不同线程运行，每次都要恢复原租户及负责人，核对取消和身份版本。
 */
record BotAttempt(BotQueue.Claim claim, BotQueue queue, BotAccess access, BotSchedule clock, BotMcpGateway gateway) {
    RunGuard guard() {
        return new RunGuard(runId -> queue.started(claim, runId), this::check);
    }

    void check() { authorized(() -> true); }

    /** 只在回调内持有个人上下文，MCP 网关在回调返回后以服务身份发出请求。 */
    <T> T authorized(Supplier<T> action) {
        var bot = claim.bot();
        return AgentApprovalQueue.withTenant(bot.getTenantId(), () ->
                access.asOperator(bot, claim.scheduled(), () -> {
                    var row = queue.running(bot, claim.execution().getId());
                    // 岗位启动次数由队列按日扣除。绑定服务身份时，还要防止在途查询使用次日的独立额度。
                    if (row.getIdentityId() != null && !clock.now().toLocalDate().equals(row.getBudgetDay())) {
                        throw new BusinessException(408, "巡检已跨日");
                    }
                    return action.get();
                }));
    }
}
