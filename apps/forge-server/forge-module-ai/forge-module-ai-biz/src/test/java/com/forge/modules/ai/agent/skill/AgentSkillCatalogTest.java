package com.forge.modules.ai.agent.skill;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 约束内置版本的解析、运行快照和旧运行兼容性。 */
class AgentSkillCatalogTest {
    private final AgentSkillCatalog registry = new AgentSkillCatalog(mock(AiSkillVersionMapper.class), mock(TenantSkillCatalog.class));
    private final ObjectMapper json = new ObjectMapper();

    /** 已发布版本只追加指纹。变更名称或方法时新增版本，保留原文件以便恢复历史运行。 */
    @Test
    void releasedSkillVersionsKeepTheirOriginalDigests() {
        var released = Map.of(
                "evidence-check@1", "0c963691f6aad381c0aad2bfeb5756adf302f9c298bf1f2e30671dc145ed0c64",
                "action-list@1", "35848f18f0760694cfde3f999bb1ea680ea2288c9f2bb5ce373981700f15272f",
                "incident-analysis@1", "0e9ac287c2e0290a09665e2f86be01c2298ff84ce0bd1f3b1b84f356c3d6f620");
        var config = new AiAgentConfig();
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        var catalog = registry.describe(config, true).catalog();
        assertEquals(released.size(), catalog.size());
        released.forEach((ref, expected) -> {
            config.setSkillBindings(List.of(ref));
            var run = new AiAgentRun();
            registry.snapshot(config, run, json);
            assertEquals(expected, json.readTree(run.getExecutionProfile()).at("/skills/0/sha256").asText(), ref);
        });
    }

    @Test
    void rejectsUnknownDuplicateOrExcessiveReferencesAndUnrelatedGraphs() {
        for (var refs : List.of(List.of("evidence-check"), List.of("action-list@2"),
                List.of("action-list@1", "action-list@1"),
                List.of("action-list@1", "evidence-check@1", "incident-analysis@1", "extra@1"))) {
            assertThrows(BusinessException.class, () -> registry.resolve(refs));
        }
        var team = new AiAgentConfig();
        team.setGraphKey("supervisor-team");
        assertThrows(BusinessException.class, () -> registry.describe(team, true));
    }

    @Test
    void absentSkillsPreserveOldProfilesAndInvalidSnapshotsStopExecution() {
        var run = new AiAgentRun();
        assertEquals("", registry.prompt(null, json));
        run.setExecutionProfile("{\"phase\":\"review\"}");
        registry.snapshot(new AiAgentConfig(), run, json);
        assertEquals("{\"phase\":\"review\"}", run.getExecutionProfile());
        assertEquals("", registry.prompt(run.getExecutionProfile(), json));
        for (String invalid : List.of("{", "[]", "{\"skills\":null}", "{\"skills\":[{}]}",
                "{\"skills\":[{\"ref\":\"action-list@1\",\"sha256\":\"changed\"}]}")) {
            assertThrows(BusinessException.class, () -> registry.prompt(invalid, json));
        }
    }

    @Test
    void orderedSkillsRemainBoundToTheRunAndNeverCopyInstructionsIntoProfile() {
        var config = new AiAgentConfig();
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        var bindings = List.of("incident-analysis@1", "action-list@1", "evidence-check@1");
        config.setSkillBindings(bindings);
        var run = new AiAgentRun();
        registry.snapshot(config, run, json);
        config.setSkillBindings(List.of());
        var prompt = registry.prompt(run.getExecutionProfile(), json);
        for (var skill : registry.resolve(bindings)) {
            assertTrue(prompt.contains(skill.instructions()));
            assertFalse(run.getExecutionProfile().contains(skill.instructions()));
            assertTrue(run.getExecutionProfile().contains(skill.ref()));
        }
        assertTrue(prompt.indexOf("异常归因") < prompt.indexOf("行动清单"));
        assertTrue(prompt.indexOf("行动清单") < prompt.indexOf("证据核对"));
    }
}
