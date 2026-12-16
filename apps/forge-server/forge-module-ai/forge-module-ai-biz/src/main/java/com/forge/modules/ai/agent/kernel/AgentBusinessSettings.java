package com.forge.modules.ai.agent.kernel;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.entity.AiAgentConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Set;

/** 从同一条 Agent 配置解析业务入口及工具白名单，供配置更新和执行前校验。 */
public record AgentBusinessSettings(Set<String> sources, Set<String> tools) {

    /** 当前同步业务入口支持单 Agent 图。无效配置拒绝运行，最多开放配置与请求共同授权的工具。 */
    public static AgentBusinessSettings from(AiAgentConfig config, ObjectMapper mapper) {
        if (!AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())
                || !ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey())) {
            throw new BusinessException("当前编排图不支持业务 Agent");
        }
        validateBudget(config);
        Set<String> sources = readCodes(config.getAllowedSources(), mapper, "调用来源");
        if (sources.isEmpty()) {
            throw new BusinessException("业务 Agent 至少需要一个允许的调用来源");
        }
        return new AgentBusinessSettings(sources, readCodes(config.getAllowedTools(), mapper, "工具范围"));
    }

    /** 实际执行的轮数、每轮工具数和整轮时限（秒），静态预览与运行使用同一规则。 */
    public record Budget(int steps, int toolsPerStep, int seconds) {}

    /** 管理员预算只能收窄代码上限，具体阶段还能进一步缩短时限。兼容入口没有静态定义。 */
    public static Budget budget(AiAgentConfig config, AgentDefinition.Spec spec, AgentDefinition.Phase phase) {
        validateBudget(config);
        int steps = config.getMaxSteps();
        int tools = config.getToolsPerStep();
        int seconds = config.getTimeoutSeconds();
        if (spec != null) {
            steps = Math.min(steps, spec.maxSteps());
            tools = Math.min(tools, spec.toolsPerStep());
            seconds = Math.min(seconds, spec.timeoutSeconds());
        }
        if (phase != null && phase.timeoutSeconds() != null) seconds = Math.min(seconds, phase.timeoutSeconds());
        return new Budget(steps, tools, seconds);
    }

    /** 所有业务模式在使用配置预算前统一校验。 */
    static void validateBudget(AiAgentConfig config) {
        Integer maxSteps = config.getMaxSteps();
        Integer toolsPerStep = config.getToolsPerStep();
        Integer timeoutSeconds = config.getTimeoutSeconds();
        if (maxSteps == null || maxSteps < 1 || maxSteps > 50
                || toolsPerStep == null || toolsPerStep < 1 || timeoutSeconds == null || timeoutSeconds < 1) {
            throw new BusinessException("业务 Agent 的工具轮数、每轮工具数或超时配置无效");
        }
    }

    private static Set<String> readCodes(String json, ObjectMapper mapper, String label) {
        if (json == null) {
            return Set.of();
        }
        JsonNode node;
        try {
            node = mapper.readTree(json);
        } catch (RuntimeException e) {
            throw new BusinessException(label + "须为合法的 JSON 数组");
        }
        if (node != null && node.isNull()) {
            return Set.of();
        }
        if (node == null || !node.isArray()) {
            throw new BusinessException(label + "须为 JSON 数组");
        }
        Set<String> codes = new HashSet<>();
        for (JsonNode item : node) {
            if (!item.isTextual() || item.asText().isBlank() || !codes.add(item.asText())) {
                throw new BusinessException(label + "须使用非空且不重复的编码");
            }
        }
        return Set.copyOf(codes);
    }
}
