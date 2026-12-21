package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.mcp.BotIdentityService;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.api.agent.McpBotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Capabilities;
import com.forge.modules.ai.entity.AiBot;

import java.util.Set;

/** 服务身份策略。先按授权逐项查询，全部成功才允许启动无工具的模型，任何部分结果均不交付。 */
record McpBotExecutor<R>(McpBotTemplate<R> template, BotIdentityService identities, BotMcpGateway gateway)
        implements BotExecutor<McpBotTemplate.Inspection, R> {
    @Override public String sourceName() { return template.sourceName(); }
    @Override public Set<String> supportedTools() { return Set.copyOf(template.supportedTools()); }
    @Override public Capabilities capabilities() { return new Capabilities(true, false, null, null); }

    /** 最多三次独立查询，每个服务上限 60 秒，另留模型与收尾时间。 */
    @Override public int leaseSeconds() { return 240; }

    @Override
    public boolean visible() {
        return AssistantAccess.has("ai:bot:query", "ai:bot:identity", "ai:mcp:query", "ai:mcp:manage");
    }

    @Override public boolean canOpen(long tenant, long config) { return visible(); }

    @Override
    public void configure(Long identity, Integer revision) {
        if (!visible()) throw new BusinessException(403, "无权为岗位绑定服务身份");
        identities.checkAssignment(identity, revision, supportedTools());
    }

    @Override
    public void authorize(AiBot bot, long config) {
        if (!AssistantAccess.has("ai:mcp:debug")) throw new BusinessException(403, "缺少 MCP 调用权限");
        configure(bot.getIdentityId(), bot.getIdentityRevision());
    }

    @Override
    public McpBotTemplate.Inspection prepare(BotAttempt attempt) {
        var row = attempt.claim().execution();
        attempt.check();
        var snapshot = gateway.patrol(row, attempt::check);
        return new McpBotTemplate.Inspection(attempt.guard(), snapshot, row.getWindowTime(), attempt.clock().now());
    }

    @Override
    public String transientFailure(int code) {
        return switch (code) {
            case 408 -> "巡检已超时或跨日，请核对本次用量后重试";
            case 429 -> "MCP 当日额度不足或租户限流，请核对服务身份用量";
            case 502 -> "外部查询未完成，请核对 MCP 调用记录";
            default -> null;
        };
    }
}
