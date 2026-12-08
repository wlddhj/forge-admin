package com.forge.modules.ai.agent.tools;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Agent 工具 SPI。通用工具由容器注册，业务工具由已授权的单次运行提供。
 */
public interface AgentTool {

    /** 数据副作用与人工确认策略分别声明，未声明的工具仅兼容既有通用对话。 */
    enum Effect { UNSPECIFIED, READ, WRITE }

    /** 业务运行只允许显式 READ 工具，写操作经 ApprovedAgent 提议并审批。 */
    default Effect effect() { return Effect.UNSPECIFIED; }

    /** 全局稳定的工具编码，用于匹配模型调用与 Agent 定义。 */
    String name();

    /** 提供给模型的能力描述。 */
    String description();

    /** 展示给会话用户的能力说明，应说明可访问的数据范围。 */
    default String capabilityDescription() { return description(); }

    /**
     * 参数说明（注入决策节点提示词），键为参数名、值为说明文案
     */
    Map<String, String> parameterSpec();

    /** 工具是否主动加入通用对话目录。业务工具默认仅限调用方按次授权。 */
    default boolean availableInConversation() {
        return false;
    }

    /** 已开放的通用工具可按服务端绑定的发起人进一步限制可见性；数据归属仍由工具执行时校验。 */
    default boolean availableToCaller(ToolExecutionContext context) { return true; }

    /** 原生工具调用的 JSON Schema。旧工具可沿用参数说明，复杂工具可声明数组和必填项。 */
    default Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        parameterSpec().forEach((name, detail) ->
                properties.put(name, Map.of("type", "string", "description", detail)));
        return Map.of("type", "object", "properties", properties);
    }

    /**
     * 是否高危（高危工具调用前需人工确认）
     */
    default boolean highRisk() {
        return false;
    }

    /**
     * 执行工具；抛出异常视为工具失败（决策节点可感知重试或转直接回答）
     */
    Object execute(Map<String, Object> args);

    /**
     * 带执行上下文的执行入口（发起者身份供工具做数据可见性决策）。
     * 默认委托单参入口——不感知上下文的工具（SQL/HTTP 等）零改动；
     * 需要按用户过滤的工具（如文档检索）覆写本方法。
     */
    default Object execute(Map<String, Object> args, ToolExecutionContext context) {
        return execute(args);
    }
}
