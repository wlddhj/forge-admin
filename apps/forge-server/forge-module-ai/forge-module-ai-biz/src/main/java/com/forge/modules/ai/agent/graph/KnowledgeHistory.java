package com.forge.modules.ai.agent.graph;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 构造仅供本次模型请求读取的工具历史。原始状态和审批凭据仅保留文档坐标或外部证据引用。 */
record KnowledgeHistory(List<?> records, boolean searched, boolean otherEvidence, List<String> labels) {
    private static final Pattern LABEL = Pattern.compile("\\[D\\d+:[a-zA-Z]+:\\d+-\\d+]");

    /** 团队以分派编号传递结论。文档定位符由服务端单独核验和附加，不让下游或总结模型猜测行号。 */
    static String deliveryText(String text) {
        if (!text.contains("[D")) return text;
        String body = LABEL.matcher(text).replaceAll("").strip();
        String suffix = "\n\n检索来源";
        return body.endsWith(suffix) ? body.substring(0, body.length() - suffix.length()).strip() : body;
    }

    /** 外部工具调用无论成功或失败都结束本轮工具规划，防止外部文本驱动新的调用。 */
    static boolean hasExternal(AgentGraphState state) {
        List<?> history = state.value(AgentGraphState.TOOL_HISTORY).map(v -> (List<?>) v).orElse(List.of());
        return history.stream().anyMatch(item -> item instanceof Map<?, ?> row
                && row.get("tool") instanceof String name && name.startsWith("mcp_"));
    }

    /** 原生协议、JSON 回退和强制总结都从原始引用重新读取。失效引用及旧版片段不可降级为原文。 */
    static KnowledgeHistory read(AgentGraphState state, ToolRegistry registry) {
        List<?> history = state.value(AgentGraphState.TOOL_HISTORY).map(v -> (List<?>) v).orElse(List.of());
        var records = new ArrayList<Object>();
        var labels = new LinkedHashSet<String>();
        boolean searched = false;
        boolean other = false;
        for (Object item : history) {
            if (item instanceof Map<?, ?> entry && entry.get("tool") instanceof String name && name.startsWith("mcp_")) {
                // 外部工具只进入总结节点。工具编码含授权指纹，执行状态也不是 Issue 等业务数据的状态。
                // 无论成功与否都不透传内部调用记录、模型参数或异常，原始记录仍供审批和审计使用。
                boolean success = "SUCCESS".equals(entry.get("status"));
                String data = success ? registry.mcpEvidence(name, entry.get("result")) : null;
                if (data != null) {
                    records.add(data);
                    other = true;
                } else {
                    records.add(success ? "外部查询结果已失效，请勿据此作答" : "外部查询失败，未取得可用数据");
                }
                continue;
            }
            if (!(item instanceof Map<?, ?> row) || !DocumentSearchTool.CODE.equals(row.get("tool"))) {
                records.add(item);
                if (item instanceof Map<?, ?> entry && "SUCCESS".equals(entry.get("status"))) other = true;
                continue;
            }
            searched = true;
            var evidence = registry.evidence(row.get("result"));
            var copy = new LinkedHashMap<Object, Object>(row);
            copy.remove("error");
            copy.put("result", evidence.isEmpty() ? DocumentSearchTool.MISSING : AgentJson.write(evidence));
            evidence.forEach(hit -> labels.add(hit.citation()));
            records.add(copy);
        }
        return new KnowledgeHistory(records, searched, other, List.copyOf(labels));
    }

    /** 完成的专家可能因其他成员待审批而跨进程复用。只附加已解析的坐标，不携带工具参数。 */
    static void attach(Map<String, Object> report, AgentGraphState state, long agent) {
        List<?> history = state.value(AgentGraphState.TOOL_HISTORY).map(v -> (List<?>) v).orElse(List.of());
        var refs = new ArrayList<DocumentSearchTool.Citation>();
        boolean searched = false;
        boolean other = false;
        for (Object item : history) {
            if (!(item instanceof Map<?, ?> row)) continue;
            if (DocumentSearchTool.CODE.equals(row.get("tool"))) {
                searched = true;
                if (row.get("result") instanceof String raw) {
                    try {
                        refs.addAll(AgentJson.readCommand(raw, DocumentSearchTool.SearchResult.class).citations());
                    } catch (RuntimeException legacy) {
                        // 旧版工具结果包含明文，不能作为可信凭据复制。
                    }
                }
            } else if ("SUCCESS".equals(row.get("status"))) {
                other = true;
            }
        }
        if (searched) {
            report.put("knowledgeAgent", agent);
            report.put("knowledgeRefs", AgentJson.write(new DocumentSearchTool.SearchResult(refs, false)));
            report.put("otherEvidence", other);
        }
    }

    /** 主管每次使用专家报告前按原专家身份复核。任一来源失效时舍弃该专家的整段推断。 */
    static KnowledgeHistory reports(AgentGraphState state, AgentGraphContext ctx) {
        List<?> history = state.value(AgentGraphState.AGENT_REPORTS).map(v -> (List<?>) v).orElse(List.of());
        var reports = new ArrayList<Object>();
        var labels = new LinkedHashSet<String>();
        boolean searched = false;
        boolean other = false;
        for (Object item : history) {
            if (ctx.structuredTeam()) {
                // 不把任务正文、内部编号或失效的衍生结论送入总结。文档坐标仍交由下面的证据核验处理。
                if (!(item instanceof Map<?, ?> report) || !TeamHandoff.validForSummary(ctx, state, report)) {
                    reports.add("一项分派未交付或输入已失效，不得据此作答");
                    continue;
                }
                var summary = new LinkedHashMap<Object, Object>(report);
                for (var key : List.of("task", "agentId", "agentCode", "usedTools", "toolCount", "delivered", TeamBatch.DEPENDENCIES)) {
                    summary.remove(key);
                }
                item = summary;
            }
            if (!(item instanceof Map<?, ?> row) || !row.containsKey("knowledgeRefs")) {
                reports.add(item);
                other = true;
                continue;
            }
            searched = true;
            var copy = new LinkedHashMap<Object, Object>(row);
            var registry = ctx.getTeamTools().get(Long.valueOf(String.valueOf(copy.remove("knowledgeAgent"))));
            String raw = String.valueOf(copy.remove("knowledgeRefs"));
            boolean mixed = Boolean.TRUE.equals(copy.remove("otherEvidence"));
            var refs = AgentJson.readCommand(raw, DocumentSearchTool.SearchResult.class).citations();
            var hits = registry == null ? List.<DocumentSearchTool.Evidence>of() : registry.evidence(raw);
            if (hits.size() != refs.size() || hits.isEmpty() && !mixed) {
                copy.put("output", DocumentSearchTool.MISSING);
            } else {
                hits.forEach(hit -> labels.add(hit.citation()));
                other |= mixed;
            }
            reports.add(copy);
        }
        return new KnowledgeHistory(reports, searched, other, List.copyOf(labels));
    }

    /** 对只有文档检索且无证据的请求直接提示缺失。引用列表取自服务端核验结果，不采信模型生成的坐标。 */
    String answer(String text) {
        if (!searched) return LABEL.matcher(text).find() ? DocumentSearchTool.MISSING : text;
        if (labels.isEmpty() && !otherEvidence) return DocumentSearchTool.MISSING;
        String checked = LABEL.matcher(text).replaceAll(match -> labels.contains(match.group()) ? match.group() : "");
        if (labels.isEmpty()) return checked + "\n\n" + DocumentSearchTool.MISSING;
        if (labels.stream().anyMatch(checked::contains)) return checked;
        return checked + "\n\n检索来源 " + String.join(" ", labels);
    }
}
