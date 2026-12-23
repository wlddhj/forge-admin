package com.forge.modules.workflow.test;

import com.aizuda.bpm.engine.entity.FlwInstance;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.framework.ai.review.ReviewAdvice.Issue;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Material;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Note;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Analysis;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Facts;
import com.forge.modules.workflow.service.WfFormReviewService;
import com.forge.modules.workflow.service.WfFormReviewService.Selection;
import com.forge.modules.workflow.service.bizview.WfBizViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 真实 FlowLong 待办、租户拦截器与表单，AI 使用本地样本。验证授权、版本和审批状态互不混淆。 */
class WorkflowReviewTenantTest extends TenantEnabledTestBase {
    @Autowired private WfFormReviewService service;
    @Autowired private WorkflowFormReviewAgent agent;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private WfBizViewService bizViews;
    @MockitoBean private AgentRuntime runtime;
    private Long process;
    private Long instance;
    private Long task;

    @BeforeEach
    void createPendingTask() {
        process = deploy("""
                {"name":"申请审核","key":"review","nodeConfig":{"nodeName":"开始","nodeKey":"start","type":0,
                 "childNode":{"nodeName":"经理","nodeKey":"check","type":1,"setType":1,"examineMode":3,
                 "nodeAssigneeList":[{"id":"2","name":"乙"}]}}}
                """);
        instance = flowLongEngine.startInstanceById(process, user(1L, "甲"), null, false, node -> {},
                () -> FlwInstance.of("project:42")).orElseThrow().getId();
        task = activeTasks(instance).getFirst().getId();
        jdbc.update("""
                INSERT INTO wf_form(id,tenant_id,name,fields) VALUES(8781,1,'采购','[
                 {"field":"name","title":"项目名称","type":"input"},
                 {"field":"purpose","title":"用途","type":"input"},
                 {"field":"receipt","title":"发票","type":"upload","required":true},
                 {"field":"hidden","title":"内部","type":"input","hidden":true}]')
                """);
        jdbc.update("INSERT INTO wf_process_ext(process_id,tenant_id,form_id,form_type) VALUES(?,1,8781,10)", process);
        jdbc.update("""
                UPDATE flw_instance SET variable='{"name":"打印机","purpose":"办公室","hidden":"隐藏材料","__title":"不外发"}'
                WHERE id=?
                """, instance);
        login("2", true);
    }

    private void login(String id, boolean complete) {
        var permissions = AuthorityUtils.createAuthorityList("workflow:instance:query", "workflow:task:query",
                "workflow:form:query");
        if (complete) permissions.addAll(AuthorityUtils.createAuthorityList("workflow:task:complete"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(id, "-", permissions));
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM wf_process_ext WHERE process_id=?", process);
        jdbc.update("DELETE FROM wf_form WHERE id=8781");
    }

    private void model(Runnable duringCall, int ref) {
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            var facts = loader.get();
            agent.guard(facts).beforeModel().run();
            var prompt = agent.prepare(facts, null).prompt();
            assertTrue(prompt.contains("打印机"));
            assertFalse(prompt.contains("办公室") || prompt.contains("隐藏") || prompt.contains("不外发")
                    || prompt.contains("发票") || prompt.contains("project:42"));
            duringCall.run();
            return new AgentOutcome<>(92L, AgentOutcome.Status.SUCCEEDED, new Analysis(List.of(1),
                    List.of(new Note("请说明项目名称对应的采购范围？", List.of(ref)))), List.of());
        }).when(runtime).runOn(eq(agent), eq(task.toString()), any());
    }

    @Test
    void checksDoNotWriteAndAnalysisUsesOnlySelectedFields() {
        var local = service.inspect(task);
        assertEquals(3, local.fields().size());
        assertEquals(List.of(3), local.findings().getFirst().slots());
        assertThrows(BusinessException.class, () -> service.analyze(task, new Selection(local.version(), List.of(3))));
        assertThrows(BusinessException.class, () -> service.analyze(task, new Selection(local.version(), List.of(1, 1))));
        verifyNoInteractions(runtime);
        model(() -> {}, 1);
        var result = service.analyze(task, new Selection(local.version(), List.of(1)));
        assertEquals(92L, result.runId());
        assertTrue(result.opinion().contains("发票") && result.opinion().contains("采购范围"));
        service.check(task, result.version());
        assertEquals(task, activeTasks(instance).getFirst().getId());
        assertEquals(local, service.inspect(task));
    }

    private record Pilot(Map<String, JsonNode> forms, List<Sample> cases) {}
    private record Sample(int id, String form, JsonNode values, List<List<Integer>> local,
                          Analysis reply, List<List<Integer>> extra) {}

    /** sample 引用首轮材料编号，keep 是应独立保留的原始追问序号（从 1 开始），merged 只计并入本地的问题。 */
    private record Replay(String id, int sample, List<Integer> selected, Analysis reply, int merged, List<Integer> keep) {}

    private Pilot pilot() throws IOException {
        try (var input = getClass().getResourceAsStream("/workflow-review-pilot.json")) {
            return JsonMapper.builder().build().readValue(input, Pilot.class);
        }
    }

    private void loadSample(Pilot pilot, Sample sample) {
        jdbc.update("UPDATE wf_form SET fields=? WHERE id=8781", pilot.forms().get(sample.form()).toString());
        jdbc.update("UPDATE flw_instance SET variable=? WHERE id=?", sample.values().toString(), instance);
    }

    /** 在真实待办上按勾选范围校验回答，只有模型传输由固定样本替代。 */
    private void replay(Analysis reply, List<Integer> selected, String label) {
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            var facts = loader.get();
            agent.guard(facts).beforeModel().run();
            assertEquals(selected, facts.fields().stream().map(Material::slot).toList(), label);
            assertTrue(reply.valid(facts), label);
            return new AgentOutcome<>(93L, AgentOutcome.Status.SUCCEEDED, reply, List.of());
        }).when(runtime).runOn(eq(agent), eq(task.toString()), any());
    }

    /** 固定首轮 20 份虚构材料、预标注及前 5 份原始回答。走本人待办读取及复核，离线回放不请求模型。 */
    @Test
    void replaysPilotWithCompleteEvidenceAndOneSentencePerIssue() throws IOException {
        var pilot = pilot();
        int localCount = 0;
        int analyzed = 0;
        int independent = 0;
        int merged = 0;
        assertEquals(20, pilot.cases().size());
        for (var sample : pilot.cases()) {
            String label = "样本 " + sample.id();
            loadSample(pilot, sample);
            var local = service.inspect(task);
            assertEquals(sample.local().size(), local.findings().size(), label);
            assertTrue(local.findings().stream().map(Issue::slots).toList().containsAll(sample.local()), label);
            localCount += local.findings().size();
            if (sample.reply() == null) continue;

            var selected = local.fields().stream().filter(Material::selectable).map(Material::slot).toList();
            replay(sample.reply(), selected, label);
            var result = service.analyze(task, new Selection(local.version(), selected));
            assertNull(result.message(), label);
            assertEquals(sample.reply().summarySlots(), result.summarySlots(), label);
            assertEquals(local.findings().stream().map(Issue::slots).toList(),
                    result.findings().stream().map(Issue::slots).toList(), label);
            assertEquals(sample.extra(), result.questions().stream().map(Note::slots).toList(), label);
            int total = sample.local().size() + sample.extra().size();
            assertEquals(total, result.opinion().lines().count(), label);
            if (sample.extra().isEmpty()) assertEquals(local.opinion(), result.opinion(), label);
            if (sample.id() == 2) {
                var amount = result.findings().getFirst();
                assertEquals("1200 + 1600 + 500 = 3300", amount.calculation().expression());
                assertEquals("3800", amount.calculation().declared());
                assertEquals("高出 500", amount.calculation().difference());
            }
            independent += total;
            merged += result.findings().stream().mapToInt(Issue::mergedQuestions).sum();
            analyzed++;
        }
        assertEquals(12, localCount);
        assertEquals(5, analyzed);
        assertEquals(4, independent);
        assertEquals(2, merged);
        assertEquals(task, activeTasks(instance).getFirst().getId());
    }

    /** 新提示词的五份回答与六组人工对照单独标注。核对具体追问，防止误删和漏合并相互抵消。 */
    @Test
    void replaysEnhancedReviewWithoutDroppingIndependentQuestions() throws IOException {
        var pilot = pilot();
        Replay[] replies;
        try (var input = getClass().getResourceAsStream("/workflow-review-plus-pilot.json")) {
            replies = JsonMapper.builder().build().readValue(input, Replay[].class);
        }
        assertEquals(11, replies.length);
        for (var row : replies) {
            var sample = pilot.cases().stream().filter(s -> s.id() == row.sample()).findFirst().orElseThrow();
            loadSample(pilot, sample);
            var local = service.inspect(task);
            replay(row.reply(), row.selected(), row.id());
            var result = service.analyze(task, new Selection(local.version(), row.selected()));
            assertNull(result.message(), row.id());
            assertEquals(row.reply().summarySlots(), result.summarySlots(), row.id());
            var kept = row.keep().stream().map(n -> row.reply().questions().get(n - 1)).toList();
            assertEquals(kept, result.questions(), row.id());
            assertEquals(row.merged(), result.findings().stream().mapToInt(Issue::mergedQuestions).sum(), row.id());
            // 省略部分明细的模拟请求也必须保留本地全量算式、原文和引用。
            assertEquals(local.findings(), result.findings().stream().map(f ->
                    new Issue(f.title(), f.text(), f.slots(), f.calculation(), 0)).toList(), row.id());
            assertEquals(local.findings().size() + kept.size(), result.opinion().lines().count(), row.id());
            service.check(task, result.version());
        }
        assertEquals(task, activeTasks(instance).getFirst().getId());
    }

    @Test
    void unselectedReferenceFallsBackToLocalEvidence() {
        var local = service.inspect(task);
        model(() -> {}, 2);
        var review = service.analyze(task, new Selection(local.version(), List.of(1)));
        assertTrue(review.questions().isEmpty());
        assertTrue(review.message().contains("本地"));
        assertEquals(local.opinion(), review.opinion());
    }

    /** 引用不足时由本地补齐复算，但不扩大勾选范围。越界追问不能借合并绕开验证。 */
    @Test
    void localCalculationNeverExpandsTheFieldsSentToTheModel() {
        jdbc.update("""
                UPDATE wf_form SET fields='[
                 {"field":"sum","type":"inputNumber","title":"总金额"},
                 {"field":"train","type":"inputNumber","title":"交通费"},
                 {"field":"stay","type":"inputNumber","title":"住宿费"}]' WHERE id=8781
                """);
        jdbc.update("""
                UPDATE flw_instance SET variable='{"sum":100,"train":40,"stay":55}' WHERE id=?
                """, instance);
        var request = new Selection(service.inspect(task).version(), List.of(1, 2));
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            var facts = loader.get();
            assertEquals(List.of(1, 2), facts.fields().stream().map(Material::slot).toList());
            var prompt = agent.prepare(facts, null).prompt();
            assertFalse(prompt.contains("住宿费") || prompt.contains("55") || prompt.contains("95"));
            return new AgentOutcome<>(94L, AgentOutcome.Status.SUCCEEDED, new Analysis(List.of(1),
                    List.of(new Note("请说明总金额与明细的差额？", List.of(1, 2)))), List.of());
        }).when(runtime).runOn(eq(agent), eq(task.toString()), any());
        var result = service.analyze(task, request);
        var amount = result.findings().getFirst();
        assertEquals(List.of(1, 2, 3), amount.slots());
        assertEquals(1, amount.mergedQuestions());
        assertEquals("40 + 55 = 95", amount.calculation().expression());
        assertTrue(result.questions().isEmpty());

        doAnswer(invocation -> new AgentOutcome<>(95L, AgentOutcome.Status.SUCCEEDED,
                new Analysis(List.of(1), List.of(new Note("请说明总金额与明细的差额？", List.of(1, 3)))), List.of()))
                .when(runtime).runOn(eq(agent), eq(task.toString()), any());
        var invalid = service.analyze(task, request);
        assertTrue(invalid.message().contains("本地"));
        assertEquals(0, invalid.findings().getFirst().mergedQuestions());
        assertEquals(result.opinion(), invalid.opinion());
    }

    @Test
    void taskTransferDuringModelCallDiscardsEverything() {
        var local = service.inspect(task);
        model(() -> jdbc.update("UPDATE flw_task_actor SET actor_id='3' WHERE task_id=?", task), 1);
        assertThrows(BusinessException.class, () -> service.analyze(task, new Selection(local.version(), List.of(1))));
        assertThrows(BusinessException.class, () -> service.check(task, local.version()));
    }

    @Test
    void wrongTenantRoleOrCompletedTaskCannotViewMaterials() {
        login("1", true);
        assertThrows(BusinessException.class, () -> service.inspect(task));
        login("2", false);
        assertThrows(BusinessException.class, () -> service.inspect(task));
        login("2", true);
        TenantContextHolder.setTenantId(2L);
        assertThrows(BusinessException.class, () -> service.inspect(task));
        TenantContextHolder.setTenantId(1L);
        jdbc.update("UPDATE flw_task_actor SET actor_type=1 WHERE task_id=?", task);
        assertThrows(BusinessException.class, () -> service.inspect(task));
        jdbc.update("UPDATE flw_task_actor SET actor_type=0 WHERE task_id=?", task);
        jdbc.update("UPDATE flw_his_instance SET end_time=CURRENT_TIMESTAMP WHERE id=?", instance);
        assertThrows(BusinessException.class, () -> service.inspect(task));
        verifyNoInteractions(runtime);
    }

    @Test
    void materialOrDefinitionChangeInvalidatesAnalysisAndAdoption() {
        var local = service.inspect(task);
        jdbc.update("UPDATE flw_instance SET variable='{}' WHERE id=?", instance);
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.analyze(task, new Selection(local.version(), List.of(1)))).getCode());
        var next = service.inspect(task);
        jdbc.update("UPDATE wf_form SET fields='[]' WHERE id=8781");
        assertEquals(409, assertThrows(BusinessException.class, () -> service.check(task, next.version())).getCode());
        verifyNoInteractions(runtime);
    }

    @Test
    void businessSourceNeverFallsBackToVariablesWhenBindingIsRevoked() {
        jdbc.update("UPDATE wf_process_ext SET form_type=20 WHERE process_id=?", process);
        when(bizViews.reviewFields("project:42", instance)).thenReturn(
                List.of(new WfBizViewField("项目名称", "授权摘要")), List.of());
        var review = service.inspect(task);
        assertEquals(1, review.fields().size());
        assertEquals("授权摘要", review.fields().getFirst().value());
        assertThrows(BusinessException.class, () -> service.check(task, review.version()));
    }
}
