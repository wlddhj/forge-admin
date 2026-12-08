package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunResult;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Evidence;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Focus;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Scope;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Tool;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 验证工作流诊断适配器的运行范围、结论解析与规则降级入口。 */
class WorkflowDiagnosisAgentAdapterTest {

    private final Scope scope = new Scope(7L, 4L, "112");
    private final Evidence delivery = new Evidence(Map.of("httpStatus", 503), "private-data", "一条记录");

    @Test
    void bindsOnlyAuthorizedInstanceAndReturnsRuntimeObservations() {
        AgentRuntime runtime = (request, observer) -> {
            assertEquals("workflow-callback-diagnosis", request.agentCode());
            assertEquals(new ToolExecutionContext(7L, 4L, "workflow.diagnosis", "workflow-instance", "112"),
                    request.scope());
            var tool = request.tools().getFirst();
            assertEquals("TERMINAL_DELIVERIES", tool.name());
            assertThrows(IllegalArgumentException.class,
                    () -> tool.execute(Map.of("instanceId", "999"), request.scope()));
            assertThrows(IllegalArgumentException.class,
                    () -> tool.execute(Map.of(), new ToolExecutionContext(7L)));
            AgentToolOutput output = (AgentToolOutput) tool.execute(Map.of(), request.scope());
            assertEquals(Map.of("httpStatus", 503), output.modelData());
            assertThrows(IllegalArgumentException.class, () -> tool.execute(Map.of(), request.scope()));
            return new AgentRunResult(91L, "SUCCEEDED", """
                    {"focus":"DELIVERY_FAILED","evidence":["D1"]}
                    """, List.of(new ToolObservation(1, tool.name(), output.value())));
        };
        var result = adapterWith(runtime).investigate(scope, tool -> {
            assertEquals(Tool.TERMINAL_DELIVERIES, tool);
            return delivery;
        });
        assertEquals(91L, result.runId());
        assertEquals(Focus.DELIVERY_FAILED, result.conclusion().focus());
        assertEquals(List.of("D1"), result.conclusion().references());
        assertEquals(delivery, result.observations().getFirst().evidence());
    }

    @Test
    void keepsRuntimeIdAndEvidenceWhenModelConclusionIsInvalid() {
        AgentRuntime runtime = (request, observer) -> new AgentRunResult(92L, "SUCCEEDED",
                "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[1]}",
                List.of(new ToolObservation(1, Tool.TERMINAL_DELIVERIES.name(), delivery)));
        var result = adapterWith(runtime).investigate(scope, tool -> delivery);
        assertEquals(92L, result.runId());
        assertNull(result.conclusion());
        assertEquals(delivery, result.observations().getFirst().evidence());
    }

    @Test
    void returnsControlToRulesWhenRuntimeIsUnavailable() {
        var beans = new StaticListableBeanFactory();
        var adapter = new WorkflowDiagnosisAgentAdapter(beans.getBeanProvider(AgentRuntime.class), new ObjectMapper());

        assertNull(adapter.investigate(scope, tool -> {
            throw new AssertionError("无 Agent 运行时时，证据由规则诊断读取");
        }));
    }

    private WorkflowDiagnosisAgentAdapter adapterWith(AgentRuntime runtime) {
        var beans = new StaticListableBeanFactory(Map.of("agentRuntime", runtime));
        return new WorkflowDiagnosisAgentAdapter(beans.getBeanProvider(AgentRuntime.class), new ObjectMapper());
    }
}
