package com.forge.modules.ai.agent;

import java.util.Map;

/**
 * Agent 运行事件（SSE 推送与前端时间线渲染依据）
 */
public final class AgentEvents {

    public enum Type {
        STEP_START, STEP_END, TOOL_CALL, TOOL_RESULT, APPROVAL_REQUIRED, CONTENT, FINAL, ERROR,
        /** 同一工具步骤内部的实时阶段，只用于展示，不生成新步骤或工具请求。 */
        TOOL_PROGRESS,
        /** 决策流式思考增量（旧前端未识别自动忽略） */
        THOUGHT,
        /** 思考模型 reasoning_content 增量（GLM 等，旧前端未识别自动忽略） */
        REASONING
    }

    public record AgentEvent(Type type, String node, String name, Map<String, Object> payload) {
    }

    private AgentEvents() {
    }
}
