package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import tools.jackson.databind.ObjectMapper;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 多轮记忆单测：近 N 次成功 run 的问答摘要构建、预算截断、空会话/无成功 run 返回 null（AC4）
 */
class ConversationMemoryTest {

    private AgentGraphRegistry registry;
    private ToolRegistry toolRegistry;
    private AgentProperties agentProperties;
    private AiAgentRunMapper runMapper;
    private AgentGraphRunner runner;
    private final MemoryRecall memories = mock(MemoryRecall.class);
    private final AiAgentRunStepMapper steps = mock(AiAgentRunStepMapper.class);

    @BeforeEach
    void setUp() {
        registry = mock(AgentGraphRegistry.class);
        toolRegistry = mock(ToolRegistry.class);
        agentProperties = new AgentProperties();
        runMapper = mock(AiAgentRunMapper.class);
        runner = new AgentGraphRunner(registry, toolRegistry, agentProperties, null,
                mock(AiAgentConfigMapper.class), runMapper, steps,
                mock(AiAgentTodoMapper.class), mock(AiAgentCheckpointMapper.class),
                mock(AiModelConfigMapper.class), mock(AiAgentTeamMapper.class),
                mock(AiAgentTeamMemberMapper.class), new ObjectMapper(), null, null, mock(AgentRunLifecycle.class),
                new AgentSkillCatalog(mock(AiSkillVersionMapper.class), mock(TenantSkillCatalog.class)), memories);
    }

    @Test
    void 无会话返回null() {
        assertNull(runner.buildConversationMemory(null, 1L));
    }

    @Test
    void 无成功run返回null() {
        when(runMapper.selectList(any())).thenReturn(List.of());
        assertNull(runner.buildConversationMemory(9L, 1L));
    }

    @Test
    void 构建问答摘要_时间正序_受预算约束() {
        AiAgentRun older = run("上月的销售总数是多少", "上 月销售 1000 件");
        AiAgentRun newer = run("本月库存余量", "本月 库存 500 件");
        // orderByDesc 查询结果按时间倒序返回
        when(runMapper.selectList(any())).thenReturn(List.of(newer, older));

        String memory = runner.buildConversationMemory(9L, 1L);

        assertTrue(memory.contains("销售 1000 件"));
        assertTrue(memory.contains("库存 500 件"));
        // 时间正序：旧问答在前
        assertTrue(memory.indexOf("销售 1000") < memory.indexOf("库存 500"));
    }

    @Test
    void 超长答案被截断() {
        agentProperties.getPrompt().setMemoryBudget(600);
        AiAgentRun run = run("问题", "答".repeat(2000));
        when(runMapper.selectList(any())).thenReturn(List.of(run));

        String memory = runner.buildConversationMemory(9L, 1L);

        assertTrue(memory.length() < 1200);
        assertTrue(memory.contains("…"));
    }

    @ParameterizedTest
    @ValueSource(strings = {DocumentSearchTool.CODE, "mcp_issue_read_old"})
    void 排除文档和MCP整轮问答并保留普通工具问答(String toolName) {
        // 模拟 Mapper 仍需表元数据，才能解析运行编号与工具编码的 Lambda 投影。
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiAgentRunStep.class);
        var sensitive = run("查询绑定资料", "原文片段");
        sensitive.setId(22L);
        var plain = run("普通问题", "普通回答");
        plain.setId(23L);
        var step = new AiAgentRunStep();
        step.setRunId(sensitive.getId());
        step.setToolName(toolName);
        var local = new AiAgentRunStep();
        local.setRunId(plain.getId());
        local.setToolName("inventory_query");
        when(runMapper.selectList(any())).thenReturn(List.of(plain, sensitive));
        when(steps.selectList(any())).thenReturn(List.of(step, local));

        String memory = runner.buildConversationMemory(9L, 1L);
        assertTrue(memory.contains("普通问题") && memory.contains("普通回答"));
        assertFalse(memory.contains("查询绑定资料"));
        assertFalse(memory.contains("原文片段"));
    }

    @Test
    void 长期记忆影响的问答不能通过短期历史重新带入() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiAgentRunStep.class);
        var old = run("项目旧名称", "已删除的记忆");
        old.setId(42L);
        when(runMapper.selectList(any())).thenReturn(List.of(old));
        when(memories.referenced(List.of(42L), true)).thenReturn(Set.of(42L));
        assertNull(runner.buildConversationMemory(9L, 1L));
    }

    private AiAgentRun run(String input, String answer) {
        AiAgentRun run = new AiAgentRun();
        run.setInputSummary(input);
        run.setFinalAnswer(answer);
        run.setStatus(AiAgentRun.STATUS_SUCCEEDED);
        return run;
    }
}
