package com.forge.modules.ai.agent;

import com.forge.modules.ai.agent.AgentEvents.AgentEvent;
import com.forge.modules.ai.agent.AgentEvents.Type;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import com.forge.modules.ai.entity.AiAgentRunStep;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 对话流、审批恢复推送与历史回看共用的展示字段。运行审计和模型上下文仍使用原始事件。 */
public final class AgentChatProgress {
    private static final Set<String> STATUSES = Set.of("SUCCESS", "FAILED", "SKIPPED", "INTERRUPTED");
    private static final Set<String> TEAM_NODES = Set.of("supervisor", "expert_pool", "expert_decide",
            "expert_approval", "expert_resume", "expert_tools", "expert_report", "expert_handoff");
    private static final Set<String> TOOLS = Set.of("document_search", "http_fetch", "sql_query", "my_todos", "workflow_backlog");

    private AgentChatProgress() {}

    /** 运行明细可按审计权限查看原有输出，但本人的结论索引只供来源接口核验，不随明细返回。 */
    public static void prepareTeamDetail(AiAgentRunStep step) {
        step.setTeamProgress(archived(step));
        String raw = step.getStepOutput();
        if (!"summary".equals(step.getNodeName()) || raw == null
                || !raw.contains("\"teamReceipt\"") && !raw.contains("\"teamRecovery\"")) return;
        try {
            var snapshot = AgentJson.readCommand(raw, Map.class);
            snapshot.remove("teamReceipt");
            snapshot.remove("teamRecovery");
            step.setStepOutput(AgentJson.write(snapshot));
        } catch (JacksonException invalid) {
            step.setStepOutput(null);
        }
    }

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
        if (raw != null && raw.length() <= ("summary".equals(step.getNodeName()) ? 262_144 : 65_536)) {
            try {
                Map<?, ?> snapshot = AgentJson.readCommand(raw, Map.class);
                if (snapshot != null) {
                    if ("summary".equals(step.getNodeName()) && snapshot.get("teamRecovery") instanceof Map<?, ?>) {
                        data.put("recoverable", true);
                    }
                    for (String key : Set.of("status", "durationMs", "firstDeltaMs", "cacheHit", "agentName", "toolTitle",
                            "serviceCode", "matchCount", "phase", "rowCount", "textLength", "round", "assignment", "approval",
                            "deliverable", "sources", "delivered", "dependsOn", "parallelism",
                            "conclusions", "conflicts", "missing", "omitted", "unlinked", "reused")) {
                        data.put(key, snapshot.get(key));
                    }
                }
            } catch (JacksonException ignored) {
                // 早期记录可能不是 JSON，禁止把无法解析的正文作为摘要。
            }
        }
        data.put("seq", step.getSeq());
        // 未计时的分派、汇报和中断也会被步骤表填成 0。仅原事件确实计过时才展示零毫秒。
        if (data.get("durationMs") != null || !Integer.valueOf(0).equals(step.getDurationMs())) {
            data.put("durationMs", step.getDurationMs());
        }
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
        boolean team = node != null && TEAM_NODES.contains(node);
        if (team) projectTeam(node, source, safe);
        // 对话和运行快照只投影汇总数量。分派与当前可读工具、文档的关联必须走本人来源接口。
        if ("summary".equals(node) && (source.containsKey("teamRecovery") || Boolean.TRUE.equals(source.get("recoverable")))) {
            safe.put("recoverable", true);
        }
        if ("summary".equals(node) && source.get("conclusions") instanceof Integer) {
            for (String key : List.of("conclusions", "conflicts", "missing", "omitted")) {
                if (source.get(key) instanceof Integer n && n >= 0 && n <= 240) safe.put(key, n);
            }
            if (Boolean.TRUE.equals(source.get("unlinked"))) safe.put("unlinked", true);
        }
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
        } else if (team && safe.containsKey("round")) {
            // 专家步骤原始名称含自由文本。实时和回看都以固定节点及受控名称展示。
            name = "";
        }
        return new AgentEvent(type, node, name, Map.copyOf(safe));
    }

    /** 只取执行图生成的轮次和分派位置。缺失时保留旧时间线，不解析模型输出、分派指令、汇报或审批详情。 */
    private static void projectTeam(String node, Map<String, Object> source, Map<String, Object> safe) {
        if (!(source.get("round") instanceof Integer round) || round <= 0) return;
        if ("expert_pool".equals(node) || ("supervisor".equals(node) && source.get("assignment") == null)) {
            safe.put("round", round);
            if ("expert_pool".equals(node) && source.get("parallelism") instanceof Integer limit && limit > 0) {
                safe.put("parallelism", limit);
            }
            return;
        }
        if (!(source.get("assignment") instanceof Integer assignment) || assignment <= 0) return;
        safe.put("round", round);
        safe.put("assignment", assignment);
        if ("expert_report".equals(node) && Boolean.TRUE.equals(source.get("reused"))) safe.put("reused", true);
        if (source.get("agentName") instanceof String name && !name.isBlank() && name.length() <= 100) {
            safe.put("agentName", name);
        }
        if ("supervisor".equals(node) && source.get("deliverable") instanceof String label
                && !label.isBlank() && label.length() <= 100) safe.put("deliverable", label);
        if ("expert_report".equals(node) && source.get("delivered") instanceof Boolean delivered) {
            safe.put("delivered", delivered);
        }
        // 只接受当前批的正整数位置。旧记录没有依赖约定，不能推断同批来源。
        var dependencies = new ArrayList<Integer>();
        if (("supervisor".equals(node) || "expert_handoff".equals(node))
                && source.get("dependsOn") instanceof List<?> slots && slots.size() <= TeamTaskPlan.BATCH_LIMIT) {
            for (var item : slots) {
                if (!(item instanceof Integer slot) || slot < 1 || slot > TeamTaskPlan.BATCH_LIMIT || slot.equals(assignment)
                        || dependencies.contains(slot)) return;
                dependencies.add(slot);
            }
            if (!dependencies.isEmpty()) safe.put("dependsOn", List.copyOf(dependencies));
        }
        // 同批交付与冻结的依赖须一一对应。只重建坐标，不能透传包含结论、参数或其他标识的对象。
        if ("expert_handoff".equals(node) && source.get("sources") instanceof List<?> refs && refs.size() <= 8) {
            var positions = new ArrayList<Map<String, Integer>>();
            for (var ref : refs) {
                if (!(ref instanceof Map<?, ?> row) || !(row.get("round") instanceof Integer prior)
                        || prior <= 0 || prior > round || !(row.get("assignment") instanceof Integer slot)
                        || slot <= 0 || slot > TeamTaskPlan.BATCH_LIMIT || prior.equals(round) && !dependencies.remove(slot)) return;
                var position = Map.of("round", prior, "assignment", slot);
                if (positions.contains(position)) return;
                positions.add(position);
            }
            if (dependencies.isEmpty()) safe.put("sources", List.copyOf(positions));
        }
        if ("expert_resume".equals(node) && source.get("approval") instanceof String decision
                && ("APPROVED".equals(decision) || "REJECTED".equals(decision))) {
            safe.put("approval", decision);
        }
    }
}
