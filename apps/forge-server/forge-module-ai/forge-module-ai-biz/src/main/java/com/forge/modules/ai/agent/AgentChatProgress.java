package com.forge.modules.ai.agent;

import com.forge.modules.ai.agent.AgentEvents.AgentEvent;
import com.forge.modules.ai.agent.AgentEvents.Type;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import com.forge.modules.ai.entity.AiAgentRunStep;
import tools.jackson.core.JacksonException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 对话流、审批恢复推送与历史回看共用的展示字段。运行审计和模型上下文仍使用原始事件。 */
public final class AgentChatProgress {
    private static final Set<String> STATUSES = Set.of("SUCCESS", "FAILED", "SKIPPED", "INTERRUPTED");
    private static final Set<String> TOOLS = Set.of("document_search", "http_fetch", "sql_query", "my_todos", "workflow_backlog");

    private AgentChatProgress() {}

    /** 第一条步骤就携带原运行编号供断线补读。模型决策增量可能包含完整调用参数，不向对话推送。 */
    public static AgentEvent live(long runId, AgentEvent event) {
        return switch (event.type()) {
            case THOUGHT, REASONING -> null;
            case STEP_START, STEP_END, TOOL_CALL, TOOL_PROGRESS, TOOL_RESULT ->
                    project(runId, event.type(), event.node(), event.name(), event.payload());
            case FINAL, APPROVAL_REQUIRED, ERROR -> {
                // 与首帧使用一致的字符串主键，避免浏览器将长整数舍入后误判为另一轮。
                var data = new LinkedHashMap<String, Object>();
                data.put("runId", Long.toString(runId));
                if (event.type() == Type.FINAL && event.payload().get("answer") instanceof String answer) {
                    data.put("answer", answer);
                } else if (event.type() == Type.APPROVAL_REQUIRED && event.payload().get("todoId") instanceof Number id) {
                    data.put("todoId", id.toString());
                } else if (event.type() == Type.ERROR) {
                    data.put("message", "Agent 执行失败");
                }
                yield new AgentEvent(event.type(), event.node(), event.name(), Map.copyOf(data));
            }
            case CONTENT -> event;
        };
    }

    /** 仅还原已经落库的步骤，序号、耗时、失败结论以记录列为准。旧版或破损快照只展示基本信息。 */
    public static AgentProgressFrame archived(AiAgentRunStep step) {
        boolean tool = "TOOL".equals(step.getStepType());
        var data = new LinkedHashMap<String, Object>();
        var raw = step.getStepOutput();
        if (raw != null && raw.length() <= 65_536) {
            try {
                Map<?, ?> snapshot = AgentJson.readCommand(raw, Map.class);
                if (snapshot != null) {
                    for (String key : Set.of("status", "firstDeltaMs", "cacheHit", "agentName", "toolTitle",
                            "serviceCode", "matchCount", "phase", "rowCount", "textLength")) {
                        data.put(key, snapshot.get(key));
                    }
                }
            } catch (JacksonException ignored) {
                // 早期记录可能不是 JSON，禁止把无法解析的正文作为摘要。
            }
        }
        data.put("seq", step.getSeq());
        data.put("durationMs", step.getDurationMs());
        data.put("failureCode", step.getErrorMsg());
        // 原步骤表把中断、跳过都存作 SUCCESS，优先保留这些更精确的事件状态。
        if (!"SUCCESS".equals(step.getStatus()) || tool
                || !("INTERRUPTED".equals(data.get("status")) || "SKIPPED".equals(data.get("status")))) {
            data.put("status", step.getStatus());
        }
        var frame = project(step.getRunId(), tool ? Type.TOOL_RESULT : Type.STEP_END, step.getNodeName(),
                tool ? step.getToolName() : "", data);
        return new AgentProgressFrame(frame.type().name(), frame.node(), frame.name(), frame.payload());
    }

    private static AgentEvent project(long runId, Type type, String node, String name, Map<String, Object> source) {
        var safe = new LinkedHashMap<String, Object>();
        safe.put("runId", Long.toString(runId));
        // 实时计时为 long，存量步骤为 int。两个出口保持相同类型，避免回放时数字变成字符串。
        for (String key : new String[]{"durationMs", "firstDeltaMs"}) {
            if (source.get(key) instanceof Number value && value.longValue() >= 0) safe.put(key, value.longValue());
        }
        for (String key : new String[]{"seq", "matchCount", "rowCount", "textLength"}) {
            if (source.get(key) instanceof Number value && value.longValue() >= 0 && value.longValue() <= Integer.MAX_VALUE) {
                safe.put(key, value.intValue());
            }
        }
        if (source.get("status") instanceof String status && STATUSES.contains(status)) safe.put("status", status);
        if (Boolean.TRUE.equals(source.get("cacheHit"))) safe.put("cacheHit", true);
        if (type == Type.TOOL_CALL || type == Type.TOOL_PROGRESS || type == Type.TOOL_RESULT) {
            for (String key : new String[]{"toolTitle", "agentName"}) {
                if (source.get(key) instanceof String text && !text.isBlank() && text.length() <= 100) safe.put(key, text);
            }
            if (source.get("serviceCode") instanceof String code && code.matches("[A-Z][A-Z0-9_]{0,31}")) {
                safe.put("serviceCode", code);
                if (source.get("phase") instanceof String phase) {
                    for (var stage : Phase.values()) {
                        if (stage.name().equals(phase)) safe.put("phase", stage.title);
                    }
                }
            }
            if ("ACCESS_DENIED".equals(source.get("failureCode"))) safe.put("failureCode", "ACCESS_DENIED");
            if ("TIMEOUT".equals(source.get("failureCode"))) safe.put("failureCode", "TIMEOUT");
            // 模型可能填入任意名称。旧工具只保留固定内置编码，动态 MCP 标识无需展示。
            if (name == null || !TOOLS.contains(name)) name = "tool";
        }
        return new AgentEvent(type, node, name, Map.copyOf(safe));
    }
}
