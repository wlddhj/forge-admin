package com.forge.modules.ai.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.TeamEvidence;
import com.forge.modules.ai.agent.TeamSummaryReceipt;
import com.forge.modules.ai.agent.TeamSummaryReceipt.Delivery;
import com.forge.modules.ai.agent.TeamSummaryReceipt.Span;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.response.AgentChatSources.Contribution;
import com.forge.modules.ai.dto.response.AgentChatSources.Finding;
import com.forge.modules.ai.dto.response.AgentChatSources.TeamResult;
import com.forge.modules.ai.dto.response.AgentChatSources.Tool;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 本人来源请求内的只读核验。所有编号只从当前运行的归档步骤取，不读检查点，不重放模型或工具。 */
final class TeamSourceReader {
    private static final Pattern REF = Pattern.compile("(?:[1-9]|[12][0-9]|30)\\.[1-8]");
    private final Map<String, Delivery> deliveries = new HashMap<>();
    private final Map<String, List<Call>> calls = new HashMap<>();
    private final Set<Access> verified = new HashSet<>();

    /** 仅收集已通过原有来源权限的调用。文档引用稍后还需要按各级接收方身份复查。 */
    private record Call(Tool tool, String name, List<DocumentSearchTool.Citation> documents) {}
    /** 同一来源可能经多条分支被引用，只在本次请求中按接收者复用通过的核验。 */
    private record Access(String ref, long reader) {}

    void record(Tool tool, String name, JsonNode data) {
        if (!tool.success() || !data.path("round").isInt() || !data.path("assignment").isInt()) return;
        String ref = data.path("round").asInt() + "." + data.path("assignment").asInt();
        var docs = new ArrayList<DocumentSearchTool.Citation>();
        if (DocumentSearchTool.CODE.equals(name)) {
            for (var item : data.path("citations")) {
                docs.add(archivedCitation(item));
            }
            require(docs.size() == tool.citations().size());
        }
        calls.computeIfAbsent(ref, ignored -> new ArrayList<>()).add(new Call(tool, name, docs));
    }

    /** 应用的 Long 序列化器把文档编号存为十进制字符串。仅兼容该字段，坐标和指纹仍按原协议严格解析。 */
    private static DocumentSearchTool.Citation archivedCitation(JsonNode item) {
        if (item instanceof ObjectNode fields && fields.path("documentId").isString()) {
            String id = fields.path("documentId").stringValue();
            require(id.matches("[1-9][0-9]{0,18}"));
            item = fields.deepCopy().put("documentId", Long.parseLong(id));
        }
        return AgentJson.readResult(item.toString(), DocumentSearchTool.Citation.class);
    }

    /** 旧步骤没有索引时保留旧来源。存在索引时必须匹配唯一总结、成员版本和确切的最终回答。 */
    TeamResult read(List<AiAgentRunStep> steps, String answer, AiAgentTeam team, List<AiAgentTeamMember> roles,
                    LongFunction<ToolRegistry> scopes, ToolExecutionContext caller) {
        var summaries = steps.stream().filter(row -> "summary".equals(row.getNodeName())
                && "SUCCESS".equals(row.getStatus())).toList();
        if (summaries.isEmpty()) return null;
        require(summaries.size() == 1);
        String raw = summaries.getFirst().getStepOutput();
        if (raw == null || !raw.contains("\"teamReceipt\"")) return null;
        require(raw.length() <= 262_144);
        Object index = AgentJson.readCommand(raw, Map.class).get("teamReceipt");
        require(index instanceof Map<?, ?>);
        var receipt = AgentJson.readResult(AgentJson.write(index), TeamSummaryReceipt.class);
        var plan = TeamTaskPlan.open(team, roles);
        require(!plan.rules().isEmpty() && plan.version(roles).equals(receipt.planVersion())
                && answer != null && DigestUtil.sha256Hex(answer).equals(receipt.answerHash()));
        require(receipt.deliveries().size() <= 240 && receipt.findings().size() <= 36);
        for (var item : receipt.deliveries()) {
            require(item != null && position(item.ref()) && !deliveries.containsKey(item.ref())
                    && item.name().length() <= 100 && !item.name().isBlank() && item.parents().size() <= 8
                    && item.parents().stream().allMatch(TeamSourceReader::position));
            deliveries.put(item.ref(), item);
        }
        require(receipt.missing().size() <= 240 && receipt.omitted().size() <= 240
                && receipt.missing().stream().allMatch(ref -> position(ref) && !deliveries.containsKey(ref))
                && receipt.omitted().stream().allMatch(ref -> position(ref) && deliveries.containsKey(ref)));
        var findings = new ArrayList<Finding>();
        int hidden = 0;
        int previous = 0;
        for (var span : receipt.findings()) {
            require(span != null && span.start() >= previous && span.end() > span.start() && span.end() <= answer.length()
                    && span.end() - span.start() <= 500 && span.sources().size() >= (span.conflict() ? 2 : 1)
                    && span.sources().size() <= 8 && new HashSet<>(span.sources()).size() == span.sources().size()
                    && span.sources().stream().allMatch(TeamSourceReader::position)
                    && span.sources().stream().noneMatch(receipt.omitted()::contains));
            previous = span.end();
            try {
                var evidence = verify(span, plan, scopes, caller);
                findings.add(new Finding(answer.substring(span.start(), span.end()), span.conflict(), evidence));
            } catch (BusinessException | JacksonException | IllegalArgumentException denied) {
                // 不把已撤权来源支撑的判断降级为另一位成员的结论，其他独立判断可继续查看。
                hidden++;
            }
        }
        return new TeamResult(findings, receipt.missing(), receipt.omitted(), receipt.unlinked(), hidden);
    }

    private List<Contribution> verify(Span span, TeamTaskPlan plan, LongFunction<ToolRegistry> scopes,
                                      ToolExecutionContext caller) {
        var contributors = new LinkedHashMap<String, Contribution>();
        var pending = new ArrayDeque<Access>();
        var seen = new HashSet<Access>();
        for (String ref : span.sources()) {
            var delivery = deliveries.get(ref);
            require(delivery != null);
            pending.add(new Access(ref, Long.parseLong(delivery.agentId())));
        }
        // 每位被引用的中间成员也要能读取其上游。按来源和读取者去重，避免多条汇合路径重复展开。
        while (!pending.isEmpty()) {
            var access = pending.remove();
            if (!seen.add(access)) continue;
            var delivery = deliveries.get(access.ref());
            var tools = calls.getOrDefault(access.ref(), List.of());
            if (!verified.contains(access)) {
                verifyAccess(delivery, access.reader(), tools, plan, scopes, caller);
                verified.add(access);
            }
            contributors.computeIfAbsent(access.ref(), key -> new Contribution(key, delivery.name(),
                    !span.sources().contains(key), tools.stream().map(call -> call.tool().seq()).toList()));
            for (String key : delivery.parents()) {
                pending.add(new Access(key, access.reader()));
                pending.add(new Access(key, Long.parseLong(deliveries.get(key).agentId())));
            }
        }
        return List.copyOf(contributors.values());
    }

    private void verifyAccess(Delivery item, long reader, List<Call> tools, TeamTaskPlan plan,
                              LongFunction<ToolRegistry> scopes, ToolExecutionContext caller) {
        long author = Long.parseLong(item.agentId());
        var required = plan.rule(author).inputAgentIds();
        var upstream = new HashSet<Long>();
        for (String key : item.parents()) {
            var parent = deliveries.get(key);
            require(parent != null);
            upstream.add(Long.parseLong(parent.agentId()));
        }
        require(upstream.equals(new HashSet<>(required)));
        require(tools.size() == item.calls() && tools.stream().allMatch(call -> item.agentId().equals(call.tool().agentId()))
                && tools.stream().map(Call::name).collect(Collectors.toSet()).equals(new HashSet<>(item.tools())));
        var refs = tools.stream().flatMap(call -> call.documents().stream()).toList();
        require(refs.size() == item.hits());
        String docs = refs.isEmpty() ? null : AgentJson.write(new DocumentSearchTool.SearchResult(refs, false));
        for (String name : item.tools()) {
            require(TeamEvidence.readable(scopes.apply(reader), caller, author == reader, name, docs));
        }
    }

    private static boolean position(String ref) {
        return ref != null && REF.matcher(ref).matches();
    }

    private static void require(boolean condition) {
        if (!condition) throw new BusinessException(403, "无法核对协作来源");
    }
}
