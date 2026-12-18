package com.forge.modules.ai.agent.graph;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 校验团队在等待其他专家审批期间，对已完成报告的再次授权。 */
class KnowledgeHistoryTest {
    @Test
    void mcpSummaryOnlyGetsCurrentEvidenceAndNeverEchoesInternalCalls() {
        String name = "mcp_issue_read_fixture";
        var state = new AgentGraphState(Map.of(AgentGraphState.TOOL_HISTORY, List.of(
                Map.of("tool", name, "args", Map.of("method", "get"), "status", "SUCCESS", "result", "ref-1"),
                Map.of("tool", name, "args", Map.of("private", "value"), "status", "FAILED", "error", "内部错误"))));
        var registry = mock(ToolRegistry.class);
        when(registry.mcpEvidence(name, "ref-1")).thenReturn("已核验的 Issue 信息").thenReturn(null);
        var active = KnowledgeHistory.read(state, registry);
        assertEquals(List.of("已核验的 Issue 信息", "外部查询失败，未取得可用数据"), active.records());
        assertTrue(active.otherEvidence());
        var revoked = KnowledgeHistory.read(state, registry);
        assertFalse(revoked.otherEvidence());
        assertEquals(List.of("外部查询结果已失效，请勿据此作答", "外部查询失败，未取得可用数据"), revoked.records());
    }

    @Test
    void revokedCompletedReportIsRemovedBeforeSupervisorCanReadItAgain() {
        var ref = new DocumentSearchTool.Citation(17, "summary", 1, 2, "test-digest");
        var raw = AgentJson.write(new DocumentSearchTool.SearchResult(List.of(ref), false));
        var state = new AgentGraphState(Map.of(AgentGraphState.TOOL_HISTORY,
                List.of(Map.of("tool", "document_search", "result", raw, "status", "SUCCESS"))));
        var report = new LinkedHashMap<String, Object>();
        report.put("output", "仅在授权时可读的汇报");
        KnowledgeHistory.attach(report, state, 123L);
        var outer = new AgentGraphState(Map.of(AgentGraphState.AGENT_REPORTS, List.of(report)));
        var registry = mock(ToolRegistry.class);
        var context = mock(AgentGraphContext.class);
        when(context.getTeamTools()).thenReturn(Map.of(123L, registry));
        when(registry.evidence(raw)).thenReturn(List.of(new DocumentSearchTool.Evidence(ref.label(), "示例", "summary", "摘要")))
                .thenReturn(List.of());
        var before = KnowledgeHistory.reports(outer, context);
        assertTrue(before.records().toString().contains("仅在授权时可读的汇报"));
        assertFalse(before.records().toString().contains("test-digest"));
        assertTrue(before.answer("结论").contains(ref.label()));
        var after = KnowledgeHistory.reports(outer, context);
        assertFalse(after.records().toString().contains("仅在授权时可读的汇报"));
        assertEquals(DocumentSearchTool.MISSING, after.answer("无依据的回答"));
    }

    @Test
    void anUnverifiedModelCitationDoesNotBecomeEvidence() {
        var history = new KnowledgeHistory(List.of(), false, false, List.of());
        assertEquals(DocumentSearchTool.MISSING, history.answer("编造来源 [D5:content:1-4]"));
        assertEquals("普通对话", history.answer("普通对话"));
    }
}
