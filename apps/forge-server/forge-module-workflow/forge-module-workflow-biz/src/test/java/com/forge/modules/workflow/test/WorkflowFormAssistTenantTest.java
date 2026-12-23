package com.forge.modules.workflow.test;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Extraction;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Facts;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Pick;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Suggestion;
import com.forge.modules.workflow.service.WfFormAssistService;
import com.forge.modules.workflow.service.WfFormAssistService.Request;
import com.forge.modules.workflow.service.WfFormAssistService.Selection;
import com.forge.modules.workflow.service.WfFormAssistService.Update;
import com.forge.modules.workflow.service.WfFormService;
import com.forge.modules.workflow.service.WfProcessDefinitionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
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

/** 真实租户拦截器、工作流表与表单授权，模型仅用合成回复。检查提取和回填不创建实例。 */
class WorkflowFormAssistTenantTest extends TenantEnabledTestBase {
    private static final long PROCESS = 8611L;
    @Autowired private WfFormAssistService service;
    @Autowired private WfFormService forms;
    @Autowired private WfProcessDefinitionService processes;
    @Autowired private WorkflowFormAgent agent;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private AgentRuntime runtime;
    private String version;

    @BeforeEach
    void seed() {
        var caller = new UserContext();
        caller.setUserId(35L);
        caller.setAccountType(0);
        UserContext.set(caller);
        jdbc.update("""
                INSERT INTO flw_process(id,tenant_id,create_id,create_by,create_time,process_key,process_name,use_scope)
                VALUES(8611,'1','35','申请人',CURRENT_TIMESTAMP,'assist','领用',1)
                """);
        jdbc.update("""
                INSERT INTO wf_process_ext(id,tenant_id,process_id,process_key,form_id,form_type,use_scope,use_scope_users,meta_info)
                VALUES(8612,1,8611,'assist',8613,10,1,'[35]','{"description":"保留"}')
                """);
        jdbc.update("""
                INSERT INTO wf_form(id,tenant_id,name,conf,fields) VALUES (8613,1,'用品','{}',?)
                """, """
                [{"type":"input","field":"reason","title":"用途"},
                 {"type":"inputNumber","field":"qty","title":"数量","props":{"min":1}},
                 {"type":"input","field":"totalAmount","title":"项目金额","props":{"type":"number"}},
                 {"type":"input","field":"department","title":"部门"},
                 {"type":"upload","field":"file","title":"附件"}]
                """);
        version = forms.getFormDetail(8613L).getFormVersion();
    }

    @AfterEach
    void cleanup() {
        UserContext.clear();
        jdbc.update("DELETE FROM wf_form WHERE id=8613");
        jdbc.update("DELETE FROM wf_process_ext WHERE id=8612");
        jdbc.update("DELETE FROM flw_process WHERE id=8611");
    }

    private void setFields(String... fields) {
        service.configure(PROCESS, new Update(service.settings(PROCESS).version(), List.of(fields)));
    }

    private void stub(Runnable duringCall) {
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            Facts facts = loader.get();
            String prompt = agent.prepare(facts, null).prompt();
            assertFalse(prompt.contains("部门") || prompt.contains("附件"));
            duringCall.run();
            return new AgentOutcome<>(91L, AgentOutcome.Status.SUCCEEDED,
                    new Extraction(List.of(new Pick(1, "培训"), new Pick(2, "12"))), List.of());
        }).when(runtime).runOn(eq(agent), eq("8611"), any());
    }

    @Test
    void configuresOnlyEligibleFieldsChecksEditsAndNeverStartsProcess() {
        assertNull(processes.getDefinitionById("8611").getAssistFormVersion());
        var original = service.settings(PROCESS);
        assertThrows(BusinessException.class, () -> setFields("file"));
        setFields("reason", "qty");
        assertEquals(version, processes.getDefinitionById("8611").getAssistFormVersion());
        assertTrue(jdbc.queryForObject("SELECT meta_info FROM wf_process_ext WHERE id=8612", String.class).contains("保留"));
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.configure(PROCESS, new Update(original.version(), List.of()))).getCode());
        stub(() -> {});
        var preview = service.suggest(PROCESS, new Request(version, "培训需 12 支"));
        assertEquals(2, preview.suggestions().size());
        assertEquals(Map.of("qty", new BigDecimal("15")), service.check(PROCESS,
                new Selection(preview.version(), Map.of("qty", "15"))));
        assertThrows(BusinessException.class, () -> service.check(PROCESS, new Selection(preview.version(), Map.of("qty", "0"))));
        assertThrows(BusinessException.class, () -> service.check(PROCESS, new Selection(preview.version(), Map.of("department", "研发"))));
        setFields();
        setFields("reason", "qty");
        assertEquals(409, assertThrows(BusinessException.class, () ->
                service.check(PROCESS, new Selection(preview.version(), Map.of("qty", "15")))).getCode());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flw_instance WHERE process_id=8611", Integer.class));
    }

    @Test
    void numberInputRequiresExplicitGrantAndReturnsACheckedDecimal() {
        setFields("reason");
        var settings = service.settings(PROCESS);
        assertTrue(settings.schema().fields().stream().anyMatch(field -> field.key().equals("totalAmount")));
        assertFalse(settings.schema().skipped().contains("项目金额"));
        assertEquals(List.of("reason"), settings.selected());
        var amount = Map.of("totalAmount", "12.50");
        assertThrows(BusinessException.class, () -> service.check(PROCESS, new Selection(settings.version(), amount)));

        setFields("reason", "totalAmount");
        stub(() -> {});
        var preview = service.suggest(PROCESS, new Request(version, "培训项目金额 12 元"));
        assertEquals("totalAmount", preview.suggestions().getLast().field().key());
        assertEquals(Map.of("totalAmount", new BigDecimal("12.50")),
                service.check(PROCESS, new Selection(preview.version(), amount)));
    }

    @Test
    void projectSuggestionsRespectGrantsAndApplyOnlyTheConfirmedFields() {
        jdbc.update("UPDATE wf_form SET fields=? WHERE id=8613", """
                [{"type":"input","field":"subject","title":"项目名称"},
                 {"type":"input","field":"amount","title":"项目金额","props":{"type":"number","max":30000}},
                 {"type":"input","field":"note","title":"备注"}]
                """);
        var request = new Request(forms.getFormDetail(8613L).getFormVersion(), "机房改造，项目预算2.5万元，请优先安排");
        // 模拟模型只摘到了数字，序号始终以本次已授权的字段为准。
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            var fields = loader.get().fields();
            int slot = fields.size() == 1 ? 1 : 2;
            assertEquals("amount", fields.get(slot - 1).key());
            return new AgentOutcome<>(92L, AgentOutcome.Status.SUCCEEDED,
                    new Extraction(List.of(new Pick(slot, "2.5"))), List.of());
        }).when(runtime).runOn(eq(agent), eq("8611"), any());

        setFields("amount");
        var restricted = service.suggest(PROCESS, request);
        assertEquals(1, restricted.suggestions().size());
        assertEquals("2.5万元", restricted.suggestions().getFirst().quote());
        assertEquals("25000", restricted.suggestions().getFirst().value());
        assertThrows(BusinessException.class, () -> service.check(PROCESS,
                new Selection(restricted.version(), Map.of("note", "请优先安排"))));

        setFields("subject", "amount", "note");
        var preview = service.suggest(PROCESS, request);
        assertTrue(preview.missing().isEmpty());
        assertEquals(List.of("机房改造", "25000", "请优先安排"),
                preview.suggestions().stream().map(Suggestion::value).toList());
        var selected = new Selection(preview.version(), Map.of("amount", preview.suggestions().get(1).value()));
        assertEquals(Map.of("amount", new BigDecimal("25000")), service.check(PROCESS, selected));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flw_instance WHERE process_id=8611", Integer.class));
    }

    @Test
    void refusesWrongTenantSuspendedProcessAndUnauthorizedApplicants() {
        setFields("qty");
        TenantContextHolder.setTenantId(2L);
        assertEquals(404, assertThrows(BusinessException.class, () -> service.settings(PROCESS)).getCode());
        TenantContextHolder.clear();
        assertEquals(403, assertThrows(BusinessException.class, () -> service.settings(PROCESS)).getCode());
        TenantContextHolder.setTenantId(1L);
        UserContext.get().setUserId(36L);
        assertEquals(403, assertThrows(BusinessException.class,
                () -> service.suggest(PROCESS, new Request(version, "12"))).getCode());
        UserContext.get().setUserId(35L);
        jdbc.update("UPDATE flw_process SET process_state=0 WHERE id=8611");
        assertThrows(BusinessException.class, () -> service.suggest(PROCESS, new Request(version, "12")));
        verifyNoInteractions(runtime);
    }

    @Test
    void timeoutKeepsOnlyTheRunIdAndSafeFailureCategory() {
        setFields("qty");
        doAnswer(invocation -> new AgentOutcome<Extraction>(92L, AgentOutcome.Status.FAILED, null,
                List.of(), "不得返回的原始错误", AgentFailureCode.MODEL_TIMEOUT))
                .when(runtime).runOn(eq(agent), eq("8611"), any());
        var result = service.suggest(PROCESS, new Request(version, "12 支"));
        assertEquals(92L, result.runId());
        assertEquals(AgentFailureCode.MODEL_TIMEOUT.message(), result.message());
        assertTrue(result.suggestions().isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flw_instance WHERE process_id=8611", Integer.class));
    }

    @Test
    void checksCurrentStartScopeAndDeploymentBeforeApplyingAValidPreview() {
        setFields("reason", "qty");
        stub(() -> {});
        var preview = service.suggest(PROCESS, new Request(version, "培训需 12 支"));
        var selection = new Selection(preview.version(), Map.of("qty", "12"));
        jdbc.update("UPDATE wf_process_ext SET use_scope_users='[36]' WHERE id=8612");
        assertEquals(403, assertThrows(BusinessException.class, () -> service.check(PROCESS, selection)).getCode());
        jdbc.update("UPDATE wf_process_ext SET use_scope_users='[35]', form_type=20 WHERE id=8612");
        assertEquals(404, assertThrows(BusinessException.class, () -> service.check(PROCESS, selection)).getCode());
        jdbc.update("UPDATE wf_process_ext SET form_type=10 WHERE id=8612");
        jdbc.update("UPDATE wf_form SET update_time=CURRENT_TIMESTAMP WHERE id=8613");
        assertEquals(409, assertThrows(BusinessException.class, () -> service.check(PROCESS, selection)).getCode());
        assertTrue(service.settings(PROCESS).stale());
    }

    @Test
    void disablesChangedFormsAndDropsResultsRevokedInFlight() {
        setFields("reason", "qty");
        stub(() -> setFields());
        assertEquals(409, assertThrows(BusinessException.class,
                () -> service.suggest(PROCESS, new Request(version, "培训需 12 支"))).getCode());
        setFields("reason", "qty");
        jdbc.update("UPDATE wf_form SET conf='{\"changed\":true}' WHERE id=8613");
        assertTrue(service.settings(PROCESS).stale());
        assertTrue(service.settings(PROCESS).selected().isEmpty());
        assertThrows(BusinessException.class, () -> service.suggest(PROCESS, new Request(version, "培训需 12 支")));
        setFields("reason");
        assertThrows(BusinessException.class, () -> service.suggest(PROCESS, new Request(version, "培训需 12 支")));
    }
}
