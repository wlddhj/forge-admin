package com.forge.modules.ai.agent.tools;

import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Candidate;

import java.util.List;

/** 工具审批下限的唯一来源。候选目录与执行时均以代码声明为准，禁止调用沿用现有白名单开关。 */
public final class ToolApprovals {
    /** 免人工审批，仍须通过角色及资源授权。 */
    public static final String NONE = "NONE";
    /** 同一会话中首次批准且执行成功后可复用。 */
    public static final String FIRST = "FIRST";
    /** 每次审批，租户可在允许的范围内调整。 */
    public static final String ALWAYS = "ALWAYS";
    /** 平台强制每次审批，租户只能禁用。 */
    public static final String REQUIRED = "REQUIRED";

    private ToolApprovals() {}

    /** 静态候选不接受客户端传入的工具类型或风险。 */
    public static Candidate candidate(AgentToolDefinition definition) {
        return candidate(definition, null);
    }

    /** 动态工具必须从已校验的服务目录取出，不能靠名称或自报的模块名降低审批下限。 */
    public static Candidate candidate(AgentTool tool) {
        return candidate(tool.definition(), tool instanceof McpAgentTool external ? external : null);
    }

    private static Candidate candidate(AgentToolDefinition definition, McpAgentTool external) {
        List<String> options;
        if (definition.effect() == AgentToolDefinition.Effect.WRITE || "sql_query".equals(definition.code())) {
            options = List.of(REQUIRED);
        } else if (external != null && external.repositoryScoped()) {
            // 第一项始终是旧客户端和新勾选工具的默认值。租户允许免审批不会自动改变 Agent 策略。
            options = external.publicReadEnabled() ? List.of(ALWAYS, FIRST, NONE) : List.of(ALWAYS, FIRST);
        } else if (definition.requiresApproval() || definition.code().startsWith("mcp_")) {
            options = List.of(REQUIRED);
        } else if (definition.scope() == AgentToolDefinition.Scope.BUSINESS) {
            options = List.of(NONE);
        } else {
            options = List.of(NONE, ALWAYS);
        }
        return new Candidate(definition.code(), definition.title(), definition.risk(), definition.requiresApproval(), options);
    }

    /** 旧数据缺少策略时采用原默认值。声明变化导致原策略不可用时只允许收紧。 */
    public static String effective(Candidate candidate, String configured) {
        var options = candidate.approvalOptions();
        if (configured == null) return options.getFirst();
        if (options.contains(configured)) return configured;
        return options.contains(ALWAYS) ? ALWAYS : REQUIRED;
    }
}
