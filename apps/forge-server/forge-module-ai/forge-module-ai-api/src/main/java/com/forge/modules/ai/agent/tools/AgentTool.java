package com.forge.modules.ai.agent.tools;

import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolDefinition;

import java.util.Map;

/**
 * Agent 工具 SPI。通用工具由容器注册，业务工具由已授权的单次运行提供。
 */
public interface AgentTool {

    /** 返回注册时声明的静态描述。绑定不同资源的实例使用同一定义。 */
    AgentToolDefinition definition();

    /** 匹配模型调用与授权时使用的稳定编码。 */
    default String name() { return definition().code(); }

    /** 业务入口只允许显式 READ 工具。 */
    default Effect effect() { return definition().effect(); }

    /** 是否需要在执行前获得人工确认。 */
    default boolean highRisk() { return definition().requiresApproval(); }

    /** 展示给会话用户的能力说明。 */
    default String capabilityDescription() { return definition().description(); }

    /** 通用工具可以进一步受部署开关限制。 */
    default boolean availableInConversation() {
        return definition().scope() == AgentToolDefinition.Scope.CONVERSATION;
    }

    /** 已开放的通用工具可按发起人进一步限制可见性；数据归属仍由工具执行时校验。 */
    default boolean availableToCaller(ToolExecutionContext context) { return true; }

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
