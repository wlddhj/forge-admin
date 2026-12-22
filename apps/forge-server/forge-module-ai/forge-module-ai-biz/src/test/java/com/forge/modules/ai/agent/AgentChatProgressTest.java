package com.forge.modules.ai.agent;

import com.forge.modules.ai.agent.AgentEvents.AgentEvent;
import com.forge.modules.ai.agent.AgentEvents.Type;
import com.forge.modules.ai.entity.AiAgentRunStep;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 对话展示边界与历史兼容性。审计记录中的正文不能借展示字段重新进入对话流。 */
class AgentChatProgressTest {
    @Test
    void excludesPrivateDeltasArgumentsAndExceptions() {
        long run = 9007199254740993L;
        var data = Map.<String, Object>of("seq", 3, "args", "private", "delta", "private",
                "output", "private", "error", "private", "serviceCode", "bad/url", "phase", "private",
                "durationMs", -1, "failureCode", "ACCESS_DENIED", "status", "FAILED");
        for (var type : List.of(Type.THOUGHT, Type.REASONING)) {
            assertNull(AgentChatProgress.live(run, new AgentEvent(type, "decision", "工具决策", data)));
        }
        var frame = AgentChatProgress.live(run, new AgentEvent(Type.TOOL_RESULT, "tools", "private", data));
        assertEquals("tool", frame.name());
        assertEquals(Map.of("runId", "9007199254740993", "seq", 3, "status", "FAILED",
                "failureCode", "ACCESS_DENIED"), frame.payload());
        var end = AgentChatProgress.live(run, new AgentEvent(Type.STEP_END, "decision", "工具决策", data));
        assertEquals(Map.of("runId", "9007199254740993", "seq", 3, "status", "FAILED"), end.payload());
    }

    @Test
    void teamProjectionAcceptsOnlyServerPositionsAndApprovalDecisions() {
        var payload = Map.<String, Object>of("seq", 12, "round", 2, "assignment", 1, "agentName", "甲",
                "agentCode", "secret", "task", "secret", "approval", "APPROVED", "output", "secret", "status", "SUCCESS");
        var event = AgentChatProgress.live(7, new AgentEvent(Type.STEP_END, "expert_resume", "secret", payload));
        assertEquals("", event.name());
        assertEquals(Map.of("runId", "7", "seq", 12, "round", 2, "assignment", 1, "agentName", "甲",
                "approval", "APPROVED", "status", "SUCCESS"), event.payload());
        var step = new AiAgentRunStep();
        step.setRunId(7L);
        step.setSeq(12);
        step.setNodeName("expert_resume");
        step.setStatus("SUCCESS");
        step.setStepOutput(AgentJson.write(payload));
        assertEquals(event.payload(), AgentChatProgress.archived(step).data());
        step.setStepOutput("""
                {"round":2,"assignment":-1,"approval":"secret","output":"secret"}
                """);
        assertEquals(Map.of("runId", "7", "seq", 12, "status", "SUCCESS"), AgentChatProgress.archived(step).data());
        var single = AgentChatProgress.live(7, new AgentEvent(Type.STEP_END, "decision", "", payload));
        assertEquals(Map.of("runId", "7", "seq", 12, "status", "SUCCESS"), single.payload());
    }

    @Test
    void legacyHandoffOnlyProjectsEarlierServerCoordinates() {
        var row = new java.util.HashMap<String, Object>();
        row.put("round", 1);
        row.put("assignment", 3);
        row.put("output", "private");
        var data = Map.<String, Object>of("round", 2, "assignment", 1, "sources", List.of(row),
                "output", "private", "deliverable", "private");
        var event = new AgentEvent(Type.STEP_END, "expert_handoff", "private", data);
        assertEquals(Map.of("runId", "7", "round", 2, "assignment", 1,
                "sources", List.of(Map.of("round", 1, "assignment", 3))), AgentChatProgress.live(7, event).payload());
        row.put("assignment", 9);
        assertNull(AgentChatProgress.live(7, event).payload().get("sources"));
        row.put("assignment", 1);
        row.put("round", 2);
        assertNull(AgentChatProgress.live(7, event).payload().get("sources"));
    }

    @Test
    void sameBatchReceiptRequiresAllDeclaredSlotsAndNeverLeaksTheirPayload() {
        var current = Map.of("round", 2, "assignment", 3, "output", "private");
        var earlier = Map.of("round", 1, "assignment", 3);
        var data = new java.util.HashMap<String, Object>(Map.of("seq", 7, "round", 2, "assignment", 1,
                "dependsOn", List.of(3), "sources", List.of(current, earlier), "status", "SUCCESS"));
        var expected = Map.of("runId", "7", "seq", 7, "round", 2, "assignment", 1, "status", "SUCCESS",
                "dependsOn", List.of(3), "sources", List.of(Map.of("round", 2, "assignment", 3), earlier));
        var event = new AgentEvent(Type.STEP_END, "expert_handoff", "private", data);
        assertEquals(expected, AgentChatProgress.live(7, event).payload());
        var step = new AiAgentRunStep();
        step.setRunId(7L);
        step.setSeq(7);
        step.setNodeName("expert_handoff");
        step.setStatus("SUCCESS");
        step.setStepOutput(AgentJson.write(data));
        assertEquals(expected, AgentChatProgress.archived(step).data());
        for (var slots : List.of(List.of(3, 3), List.of(2), List.of(3, 4), List.of(3, 1), List.of(3, 9))) {
            data.put("dependsOn", slots);
            assertNull(AgentChatProgress.live(7, event).payload().get("sources"));
        }
        data.put("dependsOn", List.of(3));
        data.put("sources", List.of(current, current));
        assertNull(AgentChatProgress.live(7, event).payload().get("sources"));
    }

    @Test
    void malformedAndOldRecordsUseOnlyKnownColumns() {
        var step = new AiAgentRunStep();
        step.setRunId(71L);
        step.setStepType("TOOL");
        step.setToolName("mcp_old_private_key");
        step.setNodeName("tools");
        step.setSeq(2);
        step.setDurationMs(39);
        step.setStatus("FAILED");
        step.setErrorMsg("private");
        for (String output : List.of("not-json", "null", "[]", "x".repeat(65537),
                """
                {"seq":3,"status":"SUCCESS","output":"private","durationMs":22}
                """)) {
            step.setStepOutput(output);
            var frame = AgentChatProgress.archived(step);
            assertEquals("tool", frame.name());
            assertEquals(Map.of("runId", "71", "seq", 2, "status", "FAILED", "durationMs", 39L), frame.data());
        }
        step.setToolName("sql_query");
        assertEquals("sql_query", AgentChatProgress.archived(step).name());
        step.setStepType("INTERRUPT");
        step.setStatus("SUCCESS");
        step.setStepOutput("{\"status\":\"INTERRUPTED\"}");
        assertEquals("INTERRUPTED", AgentChatProgress.archived(step).data().get("status"));
    }
}
