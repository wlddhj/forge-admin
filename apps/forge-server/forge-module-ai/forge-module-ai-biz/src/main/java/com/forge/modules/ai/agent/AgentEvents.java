package com.forge.modules.ai.agent;

import java.util.LinkedHashMap;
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

    /**
     * 团队分派在运行内的位置。轮次和分派序号均从 1 起，来自主管队列，成员名称取当时的配置。
     * 同一成员可能并行领取多项任务，不能以名字、工具名或事件顺序推断归属。
     */
    public record TeamTask(int round, int assignment, String agentName) {
        /** 返回附加了分派位置的独立可写副本。原始审计字段由对话出口过滤。 */
        public Map<String, Object> stamp(Map<String, Object> payload) {
            var data = new LinkedHashMap<>(payload);
            data.put("round", round);
            data.put("assignment", assignment);
            data.put("agentName", agentName);
            return data;
        }
    }

    private AgentEvents() {
    }
}
