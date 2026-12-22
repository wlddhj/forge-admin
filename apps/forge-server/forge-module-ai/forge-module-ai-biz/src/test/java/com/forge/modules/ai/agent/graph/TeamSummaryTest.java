package com.forge.modules.ai.agent.graph;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 总结与模型适配器解耦。只测试已完成的实际分派，验证输入预算、冲突补查、输出坐标和降级。 */
class TeamSummaryTest {
    private final AgentProperties properties = new AgentProperties();

    private TeamSummary summary(String... answers) {
        var ctx = new AgentGraphContext(null, Map.of(), null, event -> {}, new AtomicInteger());
        ctx.setTaskPlanVersion("plan");
        ctx.setTaskPlan(new TeamTaskPlan(List.of(new TeamTaskRule(7L, "核对", List.of()))));
        var reports = new ArrayList<Map<String, Object>>();
        for (String answer : answers) {
            reports.add(Map.of("round", 1, "assignment", reports.size() + 1, "agentId", 7L,
                    "agent", "核对员", "usedTools", List.of(), "deliverable", "核对", "output", answer,
                    "delivered", !answer.isEmpty(), "task", "秘密任务"));
        }
        var state = new AgentGraphState(Map.of(AgentGraphState.AGENT_REPORTS, reports));
        return new TeamSummary(ctx, state, KnowledgeHistory.reports(state, ctx), new PromptBudgeter(properties));
    }

    @Test
    void detectsOnlySameMetricAndUnitAcrossAssignmentsAndDoesNotDecideAWinner() {
        var input = summary("积压数量：12项\n交付率：50%", "积压数量=17 项\n交付率:50.00％", "积压数量：22件", "");
        assertFalse(input.prompt().contains("秘密任务"));
        var result = input.finish("""
                {"conclusions":[{"text":"积压数量为12项","sources":["1.1"]},
                {"text":"交付率一致","sources":["1.1","1.2"]}],"conflicts":[]}
                """);
        assertTrue(result.answer().contains("12项 和 17项"));
        assertFalse(result.answer().contains("积压数量为12项") || result.answer().contains("22件"));
        assertEquals(List.of("1.4"), result.receipt().missing());
        assertEquals(2, result.receipt().findings().size());
        var first = result.receipt().findings().getFirst();
        assertFalse(first.conflict());
        assertEquals("交付率一致", result.answer().substring(first.start(), first.end()));
        var last = result.receipt().findings().getLast();
        assertTrue(last.conflict());
        assertEquals(List.of("1.1", "1.2"), last.sources());
        assertFalse(AgentJson.write(result.receipt()).contains("交付率一致"));
    }

    @Test
    void excludesInlineCoordinatesWithoutLosingIndependentFindingsOrServerVerifiedConflicts() {
        var input = summary("北辰仓库存：120件。\n\n检索来源 [D7:content:1-3]", "北辰仓库存：100件。", "复盘建议");
        assertFalse(input.prompt().contains("检索来源") || input.prompt().contains("D7:content"));
        var result = input.finish("""
                {"conclusions":[{"text":"伪造依据 [D7:content:1-3]","sources":["1.1"]},
                  {"text":"应安排复盘","sources":["1.3"]}],
                 "conflicts":[{"text":"伪造位置 D7:content:1-3","sources":["1.1","1.2"]},
                  {"text":"伪造分派 ref 1.2","sources":["1.1","1.2"]}]}
                """);
        assertFalse(result.answer().contains("伪造") || result.receipt().unlinked());
        assertTrue(result.answer().contains("应安排复盘") && result.answer().contains("120件 和 100件"));
        assertEquals(2, result.receipt().findings().size());
        assertEquals(List.of("1.3"), result.receipt().findings().getFirst().sources());
        assertEquals(List.of("1.1", "1.2"), result.receipt().findings().getLast().sources());
    }

    @Test
    void rejectsInventedDuplicateMissingOrUntrustedCoordinatesWithoutRenderingModelJson() {
        var input = summary("有效", "", "另一路");
        for (String candidate : List.of(
                "{\"conclusions\":[{\"text\":\"伪造\",\"sources\":[\"1.2\"]}],\"conflicts\":[]}",
                "{\"conclusions\":[{\"text\":\"伪造\",\"sources\":[\"2.1\"]}],\"conflicts\":[]}",
                "{\"conclusions\":[],\"conflicts\":[{\"text\":\"伪造\",\"sources\":[\"1.1\",\"1.1\"]}]}",
                "{\"conclusions\":[],\"conflicts\":[{\"text\":\"伪造\",\"sources\":[\"1.1\"]}]}",
                "{\"conclusions\":[{\"text\":\"伪造 [D9:content:2-4]\",\"sources\":[\"1.1\"]}],\"conflicts\":[]}",
                "{\"conclusions\":[{\"text\":\"伪造\",\"sources\":[\"1.1\"],\"agentId\":1}],\"conflicts\":[]}",
                "{\"conclusions\":[null],\"conflicts\":[]}", "{\"conclusions\":", "伪造 〔第 1 轮 #1〕")) {
            var result = input.finish(candidate);
            assertTrue(result.receipt().unlinked());
            assertTrue(result.receipt().findings().isEmpty());
            assertFalse(result.answer().contains("伪造") || result.answer().contains("{"));
        }
    }

    @Test
    void keepsOnlyWholeDeliveriesAndMarksTheRestOutsideTheModelBudget() {
        properties.getPrompt().setReportsBudget(72);
        var input = summary("旧报告", "新报告");
        assertTrue(input.prompt().contains("新报告"));
        assertFalse(input.prompt().contains("旧报告"));
        var result = input.finish("""
                {"conclusions":[{"text":"不应采信","sources":["1.1"]}],"conflicts":[]}
                """);
        assertEquals(List.of("1.1"), result.receipt().omitted());
        assertTrue(result.receipt().unlinked());
        assertFalse(result.answer().contains("不应采信"));
        properties.getPrompt().setReportsPerLimit(5);
        assertTrue(summary("超出单项预算").empty());
    }

    @Test
    void legacyTextIsNotAttributedAndMissingReportsDoNotNeedAModel() {
        var result = summary("交付").finish("普通总结");
        assertTrue(result.receipt().unlinked());
        assertTrue(result.receipt().findings().isEmpty());
        assertEquals("普通总结", result.answer());
        var missing = summary("", "");
        assertTrue(missing.empty());
        var fallback = missing.finish("不得使用");
        assertFalse(fallback.answer().contains("不得使用"));
        assertTrue(fallback.answer().contains("缺少有效交付"));
        assertEquals(List.of("1.1", "1.2"), fallback.receipt().missing());
    }
}
