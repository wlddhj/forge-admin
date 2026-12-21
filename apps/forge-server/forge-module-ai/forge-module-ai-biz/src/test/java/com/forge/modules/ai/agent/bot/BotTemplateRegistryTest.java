package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentDefinition.Spec;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.api.agent.McpBotTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 单独加载业务目录即可复现启动时的校验，不读取数据库或调用工具。 */
class BotTemplateRegistryTest {
    private static final AgentToolDefinition LOOKUP =
            AgentToolDefinition.businessLookup("sample", "抽样", "test", "读取当前样本");

    private Spec spec(List<AgentToolDefinition> tools) {
        return new Spec("sample-inspection", "样本巡检", "bot.sample", "bot-execution", "核对样本", tools, 1, 1, 30);
    }

    private BotTemplateRegistry registry(AgentDefinition<?, ?> definition) {
        return new BotTemplateRegistry(new AgentCatalog(List.of(definition), null, null), null, null, null);
    }

    @Test
    void plainAgentsAreNotTemplatesAndAnUnclassifiedTemplateCannotRun() {
        var agent = mock(AgentDefinition.class);
        when(agent.spec()).thenReturn(spec(List.of()));
        assertNull(registry(agent).find("sample-inspection"));
        var unclassified = mock(BotTemplate.class);
        when(unclassified.spec()).thenReturn(spec(List.of()));
        assertThrows(IllegalArgumentException.class, () -> registry(unclassified));
        assertThrows(IllegalArgumentException.class, () -> new AgentCatalog(List.of(agent, unclassified), null, null));
    }

    @Test
    void localRequiresOneSafeSourceAndExplicitReportOptIn() {
        var template = mock(LocalBotTemplate.class);
        var source = mock(AssistantReadTool.class);
        when(source.effect()).thenReturn(AgentToolDefinition.Effect.READ);
        when(template.sourceTool()).thenReturn(source);
        when(template.spec()).thenReturn(spec(List.of()));
        assertThrows(IllegalArgumentException.class, () -> registry(template));
        when(template.spec()).thenReturn(spec(List.of(LOOKUP)));
        when(source.highRisk()).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> registry(template));
        when(source.highRisk()).thenReturn(false);
        var registry = registry(template);
        var entry = registry.visible().getFirst();
        assertFalse(entry.capabilities().serviceIdentity());
        assertFalse(entry.capabilities().reportable());
        assertThrows(BusinessException.class, () -> registry.report(entry.code()));
        assertThrows(BusinessException.class, () -> registry.require(entry.code()).configure(null, 1));
    }

    @Test
    void mcpRequiresGatewaySupportAndNeverBindsAModelTool() {
        var template = mock(McpBotTemplate.class);
        when(template.spec()).thenReturn(spec(List.of()));
        when(template.sourceName()).thenReturn("列表");
        when(template.supportedTools()).thenReturn(Set.of("unknown"));
        assertThrows(IllegalArgumentException.class, () -> registry(template));
        when(template.supportedTools()).thenReturn(Set.of("list_commits"));
        assertTrue(registry(template).require("sample-inspection").capabilities().serviceIdentity());
        when(template.spec()).thenReturn(spec(List.of(LOOKUP)));
        assertThrows(IllegalArgumentException.class, () -> registry(template));
    }
}
