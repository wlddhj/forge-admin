package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 只依赖本轮已完成的汇报及实时授权。覆盖多跳传递、失败降级和单方撤权。 */
class TeamHandoffTest {
    private final ToolRegistry a = mock(ToolRegistry.class);
    private final ToolRegistry b = mock(ToolRegistry.class);
    private final ToolRegistry c = mock(ToolRegistry.class);
    private final AgentGraphContext ctx = new AgentGraphContext(null, Map.of(), null, e -> {}, new AtomicInteger());

    TeamHandoffTest() {
        ctx.setUserId(10L);
        ctx.setTenantId(1L);
        ctx.setTaskPlan(new TeamTaskPlan(List.of(new TeamTaskRule(1L, "统计", List.of()),
                new TeamTaskRule(2L, "初审", List.of(1L)), new TeamTaskRule(3L, "复审", List.of(2L)))));
        ctx.setTeamTools(Map.of(1L, a, 2L, b, 3L, c));
        for (var registry : List.of(a, b, c)) when(registry.isAllowed(anyString(), isNull())).thenReturn(true);
    }

    private Map<String, Object> report(long agent, int round, String... tools) {
        return new LinkedHashMap<>(Map.of("round", round, "assignment", 1, "agentId", agent, "delivered", true,
                "deliverable", ctx.getTaskPlan().rule(agent).deliverable(), "output", "第" + round + "轮结论",
                "usedTools", List.of(tools), "task", "内部任务"));
    }

    private AgentGraphState history(List<Map<String, Object>> rows) {
        return new AgentGraphState(Map.of(AgentGraphState.AGENT_REPORTS, rows));
    }

    @Test
    void omittedFailedOrConcurrentSourcesCannotFallBackToOlderRounds() {
        var previous = report(1L, 1);
        var current = report(1L, 2);
        var handoff = new TeamHandoff(ctx, history(List.of(previous, current)), 2, 3);
        assertTrue(handoff.prompt().contains("第2轮结论"));
        assertFalse(handoff.prompt().contains("第1轮结论"));
        current.put("delivered", false);
        assertThrows(BusinessException.class, handoff::prompt);
        var sameRound = new AgentGraphState(Map.of(AgentGraphState.AGENT_REPORTS, List.of(previous),
                AgentGraphState.DISPATCH_QUEUE, List.of(Map.of("agentId", "1"))));
        assertThrows(BusinessException.class, () -> new TeamHandoff(ctx, sameRound, 2, 2).prompt());
        assertThrows(BusinessException.class, () -> new TeamHandoff(ctx, history(List.of(previous)), 3, 2).prompt());
    }

    @Test
    void sameBatchAndEarlierInputsCanBeCombinedWithoutFallingBackToReplacedWork() {
        ctx.setTaskPlan(new TeamTaskPlan(List.of(new TeamTaskRule(1L, "销售", List.of()),
                new TeamTaskRule(2L, "库存", List.of()), new TeamTaskRule(3L, "分析", List.of(1L, 2L)))));
        var saved = report(1, 1);
        var old = report(2, 1);
        old.put("assignment", 2);
        old.put("output", "失效库存");
        var fresh = report(2, 2);
        fresh.put("assignment", 2);
        var state = history(List.of(saved, old));
        var dispatch = Map.of("dependsOn", List.of(2));
        var handoff = new TeamHandoff(ctx, state, 3, 2, dispatch, List.of(fresh));
        String prompt = handoff.prompt();
        assertTrue(prompt.contains("第1轮结论"));
        assertTrue(prompt.contains("第2轮结论"));
        assertFalse(prompt.contains("失效库存"));
        assertThrows(BusinessException.class, () -> new TeamHandoff(ctx, state, 3, 2, dispatch, List.of()).prompt());
        fresh.put("delivered", false);
        assertThrows(BusinessException.class, handoff::prompt);
    }

    @Test
    void sameBatchChainOnlyExposesDirectResultsAndChecksTransitiveAccessAgain() {
        var old = report(1, 1);
        var a2 = report(1, 2, "workflow_backlog");
        a2.put("assignment", 3);
        var b2 = report(2, 2);
        b2.put("assignment", 2);
        b2.put("dependsOn", List.of(3));
        b2.put("output", "中间结论");
        var c2 = report(3, 2);
        c2.put("dependsOn", List.of(2));
        var handoff = new TeamHandoff(ctx, history(List.of(old)), 3, 2, c2, List.of(a2, b2));
        assertTrue(handoff.prompt().contains("中间结论"));
        assertFalse(handoff.prompt().contains("轮结论"));
        var all = history(List.of(old, c2, b2, a2));
        assertTrue(TeamHandoff.validForSummary(ctx, all, c2));
        when(c.isAllowed("workflow_backlog", null)).thenReturn(false);
        assertFalse(TeamHandoff.validForSummary(ctx, all, c2));
        assertThrows(BusinessException.class, handoff::prompt);
        assertThrows(BusinessException.class, () ->
                new TeamHandoff(ctx, history(List.of(old)), 2, 2, b2, List.of()).prompt());
    }

    @Test
    void intermediaryLosingAccessBlocksDerivedConclusionsIncludingInFinalSummary() {
        var upstream = report(1L, 1, "workflow_backlog");
        var middle = report(2L, 2);
        var history = history(List.of(upstream, middle));
        var handoff = new TeamHandoff(ctx, history, 3, 3);
        assertTrue(handoff.prompt().contains("第2轮结论"));
        assertFalse(handoff.prompt().contains("第1轮结论"));
        assertFalse(handoff.prompt().contains("内部任务"));
        doThrow(new BusinessException(403, "已撤权")).when(b).checkReplay(eq("workflow_backlog"), any());
        assertThrows(BusinessException.class, handoff::requireReadable);
        assertFalse(TeamHandoff.validForSummary(ctx, history, middle));
        assertTrue(TeamHandoff.validForSummary(ctx, history, upstream));
        when(a.isAllowed("workflow_backlog", null)).thenReturn(false);
        assertFalse(TeamHandoff.validForSummary(ctx, history, upstream));
    }

    @Test
    void sensitiveToolsAndRevokedPersonalDocumentsCannotBeShared() {
        when(b.requiresApproval(List.of("sql_query"))).thenReturn(true);
        for (var code : List.of("http_fetch", "mcp_issue_read", "sql_query")) {
            var source = report(1, 1, code);
            assertThrows(BusinessException.class, () -> new TeamHandoff(ctx, history(List.of(source)), 2, 2).prompt());
        }
        var source = report(1, 1, DocumentSearchTool.CODE);
        var ref = new DocumentSearchTool.Citation(17, "summary", 1, 2, "test-digest");
        var raw = AgentJson.write(new DocumentSearchTool.SearchResult(List.of(ref), false));
        source.put("knowledgeRefs", raw);
        var hits = List.of(new DocumentSearchTool.Evidence(ref.label(), "示例", "summary", "原始正文"));
        when(a.evidence(raw)).thenReturn(hits);
        when(b.evidence(raw)).thenReturn(hits).thenReturn(List.of());
        var handoff = new TeamHandoff(ctx, history(List.of(source)), 2, 2);
        assertFalse(handoff.prompt().contains("原始正文"));
        assertThrows(BusinessException.class, handoff::prompt);
    }

    @Test
    void oversizedAnswersAndFailuresCannotBeReportedAsDelivered() {
        var report = report(1, 1);
        var state = new AgentGraphState(Map.of(SupervisorTeamGraph.SUB_DELIVERED, true));
        for (String answer : List.of("", "a".repeat(601), DocumentSearchTool.MISSING)) {
            TeamHandoff.finish(report, state, answer);
            assertEquals(false, report.get("delivered"));
        }
        var failed = new AgentGraphState(Map.of(SupervisorTeamGraph.SUB_DELIVERED, true,
                AgentGraphState.TOOL_HISTORY, List.of(Map.of("tool", "read", "status", "FAILED"))));
        TeamHandoff.finish(report, failed, "成功");
        assertEquals(false, report.get("delivered"));
    }
}
