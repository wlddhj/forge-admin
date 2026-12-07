package com.forge.modules.ai.api.agent;

/**
 * 业务工具的结构化输出。
 *
 * @param modelData 可进入模型上下文的有限数据
 * @param value 仅供本次 Java 调用方校验业务证据的结果
 * @param summary 可进入通用运行历史的简短摘要
 */
public record AgentToolOutput(Object modelData, Object value, String summary) {

    /** 摘要由业务工具显式提供，供通用运行历史显示。 */
    public AgentToolOutput {
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("业务工具必须提供可审计摘要");
        }
    }
}
