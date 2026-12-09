package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool.NoArguments;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Evidence;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.EvidenceAccess;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Focus;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Scope;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Tool;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证迁移后的业务定义绑定实例，未取得有效模型结果时仍交回规则诊断。 */
class WorkflowDiagnosisAgentAdapterTest {
    private final Scope scope = new Scope(7L, 4L, "112");
    private final Evidence delivery = new Evidence(Map.of("httpStatus", 503), "private-data", "一条记录");
    private final EvidenceAccess access = new EvidenceAccess(tool -> delivery, (answer, observations) -> "已核验投递结果");

    @Test
    void bindsOnlyAuthorizedInstanceAndReturnsRuntimeObservations() {
        AgentRuntime runtime = mock(AgentRuntime.class);
        var adapter = adapter(runtime);
        var context = new ToolExecutionContext(7L, 4L, "workflow.diagnosis", "workflow-instance", "112");
        var tool = (TypedReadTool<?, ?>.Binding) adapter.prepare(access, context).tools().getFirst();
        assertThrows(IllegalArgumentException.class, () -> tool.execute(Map.of("id", 9), context));
        assertThrows(IllegalArgumentException.class, () -> tool.read(new NoArguments(), new ToolExecutionContext(1L)));
        var output = tool.read(new NoArguments(), context);
        assertEquals(delivery.modelData(), output.modelData());
        assertThrows(IllegalArgumentException.class, () -> tool.read(new NoArguments(), context));
        when(runtime.runOn(same(adapter), eq("112"), any())).thenReturn(new AgentOutcome<>(91L,
                AgentOutcome.Status.SUCCEEDED, new WorkflowDiagnosisAgentAdapter.Answer(Focus.DELIVERY_FAILED, List.of("D1")),
                List.of(new ToolObservation(1, tool.name(), output.value()))));
        var result = adapter.investigate(scope, access);
        assertEquals(91L, result.runId());
        assertEquals(Focus.DELIVERY_FAILED, result.conclusion().focus());
        assertEquals(delivery, result.observations().getFirst().evidence());
    }

    @Test
    void invalidAnswerKeepsCollectedEvidence() {
        var runtime = mock(AgentRuntime.class);
        var adapter = adapter(runtime);
        when(runtime.runOn(same(adapter), any(), any())).thenReturn(new AgentOutcome<>(92L, AgentOutcome.Status.INVALID_OUTPUT,
                null, List.of(new ToolObservation(1, Tool.TERMINAL_DELIVERIES.name(), delivery))));
        var result = adapter.investigate(scope, access);
        assertNull(result.conclusion());
        assertEquals(delivery, result.observations().getFirst().evidence());
    }

    @Test
    void missingRuntimeUsesRules() {
        var adapter = new WorkflowDiagnosisAgentAdapter(new StaticListableBeanFactory().getBeanProvider(AgentRuntime.class));
        assertNull(adapter.investigate(scope, access));
    }

    private WorkflowDiagnosisAgentAdapter adapter(AgentRuntime runtime) {
        return new WorkflowDiagnosisAgentAdapter(new StaticListableBeanFactory(Map.of("runtime", runtime)).getBeanProvider(AgentRuntime.class));
    }
}
