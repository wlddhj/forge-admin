package com.forge.modules.ai.client;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.AgentJson;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.databind.ObjectMapper;

/** 将工具定义发布给模型。图运行时负责执行、授权和审批。 */
public class AgentToolCallback implements ToolCallback {

    private final ToolDefinition definition;

    public AgentToolCallback(AgentTool agentTool, ObjectMapper objectMapper) {
        var tool = agentTool.definition();
        this.definition = ToolDefinition.builder()
                .name(tool.code())
                .description(tool.description() + (tool.requiresApproval() ? "（高危，需人工确认）" : ""))
                .inputSchema(objectMapper.writeValueAsString(AgentJson.toolSchema(tool)))
                .build();
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return definition;
    }

    /** 防止传输层误启用自动执行时绕过图的工具授权。 */
    @Override
    public String call(String toolInput) {
        throw new UnsupportedOperationException("Agent 工具由已授权的运行执行");
    }
}
