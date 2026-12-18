package com.forge.modules.ai.dto.response;

import com.forge.modules.ai.api.agent.AgentToolDefinition;

import java.util.List;

/** Agent 配置的工具能力。业务工具的实际开放范围还由调用入口按资源确定。 */
public record AgentToolsResponse(String agentCode, String agentName, boolean enabled, Source source,
                                 List<ToolItem> tools, List<String> configuredCodes) {
    /** 工具范围的配置来源。 */
    public enum Source { CONVERSATION, BUSINESS_DEFINITION, BUSINESS_CONFIG }

    /** approvalMode 只返回当前用户可见对话工具的生效策略。全局目录和业务工具仅展示静态声明。 */
    public record ToolItem(AgentToolDefinition definition, boolean available, List<AgentReference> agents, String approvalMode) {}

    /** 声明或继承该工具的 Agent，enabled 对应 Agent 配置的启停状态。 */
    public record AgentReference(String code, String name, boolean enabled) {}
}
