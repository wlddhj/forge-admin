package com.forge.modules.workflow.test;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DeliveryEvidence;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DiagnosisMode;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DiagnosisStep;
import com.forge.modules.workflow.entity.WfCallbackRecord;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Conclusion;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Evidence;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.EvidenceAccess;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Focus;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Investigation;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Observation;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Scope;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Tool;
import com.forge.modules.workflow.service.WfProcessDiagnosisService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 验证诊断复用真实实例查询，并按当前租户、终态事件和结束时间读取审计。 */
class InstanceDiagnosisTenantTest extends TenantEnabledTestBase {

    @Autowired
    private WfProcessDiagnosisService diagnosisService;
    @Autowired
    private WfProcessInstanceService instanceService;
    @Autowired
    private WfCallbackRecordMapper recordMapper;
    @MockitoBean
    private InstanceDiagnosisAgent agent;

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    @Test
    void readsOnlyCurrentTenantTerminalRecordsAndRetainsMixedOutcomes() {
        setAccountType(1);
        Long instanceId = startInstance("diagnosis_scope");
        assertEquals("流程尚未结束", diagnosisService.diagnose(instanceId.toString()).title());

        LocalDateTime endTime = finishInstance(instanceId);
        var noRecord = diagnosisService.diagnose(instanceId.toString());
        assertTrue(noRecord.deliveries().isEmpty());
        assertTrue(noRecord.findings().stream().anyMatch(text -> text.contains("异步投递")));

        saveRecord(instanceId, 1L, 11L, "taskCompleted", endTime.plusSeconds(1), "FAILED", 500);
        saveRecord(instanceId, 1L, 12L, "instanceFinished", endTime.plusSeconds(1), "FAILED", 503);
        String success = saveRecord(instanceId, 1L, 12L, "instanceFinished", endTime.plusSeconds(2), "SUCCESS", 204);
        String failure = saveRecord(instanceId, 1L, 13L, "instanceFinished", endTime.plusSeconds(3), "FAILED", 500);
        TenantContextHolder.setTenantId(2L);
        saveRecord(instanceId, 2L, 14L, "instanceFinished", endTime.plusSeconds(4), "SUCCESS", 200);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> diagnosisService.diagnose(instanceId.toString())).getCode());

        TenantContextHolder.setTenantId(1L);
        var diagnosis = diagnosisService.diagnose(instanceId.toString());
        assertEquals(List.of(failure, success), diagnosis.deliveries().stream().map(DeliveryEvidence::recordId).toList());
        assertTrue(diagnosis.findings().stream().anyMatch(text -> text.contains("仍待接收方确认")));
        assertTrue(diagnosis.findings().stream().anyMatch(text -> text.contains("投递失败")));
    }

    @Test
    void flagsEvidenceThatCouldBeARetryOfAnOlderTerminalEvent() {
        setAccountType(1);
        Long instanceId = startInstance("diagnosis_history");
        LocalDateTime endTime = finishInstance(instanceId);
        saveRecord(instanceId, 1L, 11L, "instanceFinished", endTime.minusSeconds(1), "FAILED", 500);
        String recent = saveRecord(instanceId, 1L, 11L, "instanceFinished", endTime.plusSeconds(1), "SUCCESS", 204);

        var diagnosis = diagnosisService.diagnose(instanceId.toString());
        assertEquals("查到终态投递记录，事件归属待确认", diagnosis.title());
        assertEquals(List.of(recent), diagnosis.deliveries().stream().map(DeliveryEvidence::recordId).toList());
    }

    @Test
    void requiresAnAdministratorAndATenantScope() {
        setAccountType(0);
        assertEquals(403, assertThrows(BusinessException.class, () -> diagnosisService.diagnose("1")).getCode());
        setAccountType(1);
        TenantContextHolder.clear();
        assertEquals(403, assertThrows(BusinessException.class, () -> diagnosisService.diagnose("1")).getCode());
    }

    @Test
    void platformAdministratorCanDiagnoseOnlyTheSelectedTenant() {
        setAccountType(2);
        String instanceId = startInstance("diagnosis_platform_admin").toString();
        assertEquals("流程尚未结束", diagnosisService.diagnose(instanceId).title());

        TenantContextHolder.setTenantId(2L);
        assertEquals(404, assertThrows(BusinessException.class, () -> diagnosisService.diagnose(instanceId)).getCode());
    }

    @Test
    void agentCanFinishAfterOneToolAndCiteTheOriginalRecord() {
        setAccountType(1);
        Long instanceId = startInstance("diagnosis_agent_delivery");
        LocalDateTime endTime = finishInstance(instanceId);
        String record = saveRecord(instanceId, 1L, 11L, "instanceFinished", endTime.plusSeconds(1), "FAILED", 503);
        when(agent.investigate(any(), any())).thenAnswer(invocation -> {
            Scope scope = invocation.getArgument(0);
            assertEquals(instanceId.toString(), scope.instanceId());
            assertEquals(1L, scope.tenantId());
            EvidenceAccess access = invocation.getArgument(1);
            var conclusion = new Conclusion(Focus.DELIVERY_FAILED, List.of("D1"));
            var evidence = List.of(new Observation(Tool.TERMINAL_DELIVERIES, access.read().apply(Tool.TERMINAL_DELIVERIES)));
            assertEquals("查到终态回调投递失败", access.verifiedSummary().apply(conclusion, evidence));
            return new Investigation(42L, conclusion, evidence);
        });

        var diagnosis = diagnosisService.diagnose(instanceId.toString());
        assertEquals(DiagnosisMode.AGENT, diagnosis.diagnosisMode());
        assertEquals("查到终态回调投递失败", diagnosis.title());
        assertEquals(List.of(record), diagnosis.citedRecordIds());
        assertEquals("42", diagnosis.runId());
        assertEquals(List.of("核验流程实例", "查询终态投递"),
                diagnosis.steps().stream().map(DiagnosisStep::title).toList());
    }

    @Test
    void emptyDeliveriesLeadToSubscriptionCheck() {
        setAccountType(1);
        Long instanceId = startInstance("diagnosis_agent_no_deliveries");
        finishInstance(instanceId);
        when(agent.investigate(any(), any())).thenAnswer(invocation -> {
            EvidenceAccess access = invocation.getArgument(1);
            Evidence deliveries = access.read().apply(Tool.TERMINAL_DELIVERIES);
            assertEquals(List.of(), deliveries.modelData().get("records"));
            Evidence subscriptions = access.read().apply(Tool.CALLBACK_SUBSCRIPTIONS);
            return new Investigation(44L, new Conclusion(Focus.NO_MATCHING_SUBSCRIPTION, List.of()),
                    List.of(new Observation(Tool.TERMINAL_DELIVERIES, deliveries),
                            new Observation(Tool.CALLBACK_SUBSCRIPTIONS, subscriptions)));
        });

        var diagnosis = diagnosisService.diagnose(instanceId.toString());
        assertEquals(DiagnosisMode.AGENT, diagnosis.diagnosisMode());
        assertEquals("44", diagnosis.runId());
        assertEquals(List.of("核验流程实例", "查询终态投递", "核对回调订阅"),
                diagnosis.steps().stream().map(DiagnosisStep::title).toList());
        assertTrue(diagnosis.citedRecordIds().isEmpty());
    }

    @Test
    void rejectsUnsupportedCitationAndCompletesMissingChecksWithRules() {
        setAccountType(1);
        Long instanceId = startInstance("diagnosis_agent_invalid_evidence");
        LocalDateTime endTime = finishInstance(instanceId);
        saveRecord(instanceId, 1L, 11L, "instanceFinished", endTime.plusSeconds(1), "SUCCESS", 204);
        when(agent.investigate(any(), any())).thenAnswer(invocation -> {
            EvidenceAccess access = invocation.getArgument(1);
            var claimedFailure = new Conclusion(Focus.DELIVERY_FAILED, List.of("D1"));
            var unsupportedReference = new Conclusion(Focus.DELIVERY_SUCCEEDED, List.of("D9"));
            var evidence = List.of(new Observation(Tool.TERMINAL_DELIVERIES, access.read().apply(Tool.TERMINAL_DELIVERIES)));
            assertNull(access.verifiedSummary().apply(claimedFailure, evidence));
            assertNull(access.verifiedSummary().apply(unsupportedReference, evidence));
            return new Investigation(43L, null, evidence);
        });

        var diagnosis = diagnosisService.diagnose(instanceId.toString());
        assertEquals(DiagnosisMode.RULE, diagnosis.diagnosisMode());
        assertTrue(diagnosis.citedRecordIds().isEmpty());
        assertEquals("43", diagnosis.runId());
        assertEquals(List.of(
                new DiagnosisStep("查询终态投递", "查到 1 个回调的最近记录。", DiagnosisMode.AGENT),
                new DiagnosisStep("核对回调订阅", "查到 0 个已启用的终态回调订阅。", DiagnosisMode.RULE)),
                diagnosis.steps().subList(1, 3));
    }

    private Long startInstance(String key) {
        Long processId = deploy("""
                {"name":"诊断测试","key":"%s",
                 "nodeConfig":{"nodeName":"发起人","nodeKey":"start","type":0,
                   "childNode":{"nodeName":"审批","nodeKey":"ap1","type":1,"setType":1,"examineMode":3,
                     "nodeAssigneeList":[{"id":"2","name":"审批人乙"}]}}}
                """.formatted(key));
        return flowLongEngine.startInstanceById(processId, user(1L, "发起人"), Map.of()).orElseThrow().getId();
    }

    private LocalDateTime finishInstance(Long instanceId) {
        flowLongEngine.executeTask(activeTasks(instanceId).getFirst().getId(), user(2L, "审批人乙"), null);
        return instanceService.getInstanceById(instanceId.toString()).getEndTime();
    }

    private String saveRecord(Long instanceId, Long tenantId, Long callbackId, String eventType,
                              LocalDateTime time, String status, int httpStatus) {
        WfCallbackRecord record = new WfCallbackRecord();
        record.setTenantId(tenantId);
        record.setCallbackId(callbackId);
        record.setCallbackName("回调 " + callbackId);
        record.setEventType(eventType);
        record.setInstanceId(instanceId);
        record.setCreateTime(time);
        record.setStatus(status);
        record.setHttpStatus(httpStatus);
        record.setRetryCount(0);
        recordMapper.insert(record);
        return record.getId().toString();
    }

    private static void setAccountType(int accountType) {
        UserContext context = new UserContext();
        context.setUserId(1L);
        context.setAccountType(accountType);
        UserContext.set(context);
    }
}
