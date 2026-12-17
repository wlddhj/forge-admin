package com.forge.modules.ai.agent.kernel;

import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentRunRequest;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.config.TestAiMetrics;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiConversationMapper;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AiModelResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 用数据库配置驱动独立样例，验证真实图、跨线程授权、统一审计和旧入口隔离。 */
class AgentBusinessRuntimeTest {

    private static final String CODE = "sample-review";
    private static final ToolExecutionContext SCOPE = new ToolExecutionContext(8L, 3L, "review.view", "review", "35");
    private static final String PRIVATE_INPUT = "private-input";
    private static final String PRIVATE_VALUE = "private-value";

    private final ObjectMapper mapper = new ObjectMapper();
    private final LlmClient llm = mock(LlmClient.class);
    private final NativeToolCalling nativeTools = mock(NativeToolCalling.class);
    private final AiAgentConfigMapper configs = mock(AiAgentConfigMapper.class);
    private final AiAgentRunMapper runs = mock(AiAgentRunMapper.class);
    private final AiAgentRunStepMapper steps = mock(AiAgentRunStepMapper.class);
    private final AiAgentCheckpointMapper checkpoints = mock(AiAgentCheckpointMapper.class);
    private final AiAgentTodoMapper todos = mock(AiAgentTodoMapper.class);
    private final AiModelConfig model = new AiModelConfig();

    private AgentGraphRunner runner;
    private AgentRuntimeImpl runtime;

    @BeforeEach
    void setUp() {
        var user = new UserContext();
        user.setUserId(SCOPE.userId());
        UserContext.set(user);
        TenantContextHolder.setTenantId(SCOPE.tenantId());

        var properties = new AgentProperties();
        var parser = new DecisionJsonParser(mapper);
        var multimodal = new MultimodalSupport(llm, parser, properties, new LocalCaches(), TestAiMetrics.noop());
        Executor workers = command -> Thread.ofVirtual().inheritInheritableThreadLocals(false).start(command);
        var graph = new ConversationalAssistantGraph(llm, mapper, parser, multimodal,
                mock(TableSchemaInspector.class), mock(TableColumnSchemaCache.class), new PromptBudgeter(properties),
                nativeTools, workers, workers, new ToolParallelExecutor(workers, workers, mapper), new AiModuleConfig());
        var models = mock(AiModelConfigMapper.class);
        model.setModelType("text");
        model.setStatus(1);
        model.setId(9L);
        model.setModelName("test");
        when(models.selectOne(any())).thenReturn(model);
        var legacyTool = new SampleTool("sql_query", scope -> {
            throw new AssertionError("业务运行不得执行通用 SQL 工具");
        });
        var documents = new DocumentSearchTool(mock(AiDocumentMapper.class));
        var restricted = mock(AgentTool.class);
        when(restricted.name()).thenReturn("restricted_lookup");
        when(restricted.effect()).thenReturn(Effect.READ);
        when(restricted.definition()).thenReturn(new AgentToolDefinition("restricted_lookup", "专属检索",
                "test", AgentToolDefinition.Scope.CONVERSATION, Effect.READ, false,
                "专属检索", AgentToolDefinition.objectSchema(Map.of())));
        when(restricted.capabilityDescription()).thenReturn("专属检索");
        when(restricted.availableInConversation()).thenReturn(true);
        when(restricted.availableToCaller(ToolExecutionContext.of(9L))).thenReturn(true);
        runner = new AgentGraphRunner(new AgentGraphRegistry(List.of(graph)), new ToolRegistry(List.of(legacyTool, documents, restricted)),
                properties, null, configs, runs, steps, todos, checkpoints, models,
                mock(AiAgentTeamMapper.class), mock(AiAgentTeamMemberMapper.class), mapper,
                mock(AiConversationMapper.class), new AiModelResolver(models, new AiModuleConfig()), new AgentRunLifecycle(runs, todos, null),
                new AgentSkillCatalog(mock(AiSkillVersionMapper.class), mock(TenantSkillCatalog.class)), mock(MemoryRecall.class));
        runtime = new AgentRuntimeImpl(configs, runner, new TenantProperties(), mapper, new AgentCatalog(List.of(), configs, mapper), null,
                org.mockito.Mockito.mock(EvaluationOverlay.class));
    }

    @AfterEach
    void clearScope() {
        UserContext.clear();
        TenantContextHolder.clear();
    }

    @Test
    void typedToolUsesItsRecordForSchemaValidationAndOnlyCallsTheAuthorizedLookupOnce() {
        var calls = new AtomicInteger();
        var descriptor = new TypedReadTool<>("read_state", "查询状态", "test", "查询指定范围内的状态", PageArgument.class, String.class);
        var tool = descriptor.bindOnce(SCOPE, page -> {
            calls.incrementAndGet();
            return new TypedReadTool.Output<>(List.of(page.size()), "已核对", "完成核对");
        });
        var registry = new ToolRegistry(List.of(tool));
        assertTrue(registry.describeTools().contains("\"size\""));
        assertThrows(RuntimeException.class, () -> registry.execute(tool.name(), Map.of(), SCOPE));
        assertThrows(RuntimeException.class, () -> registry.execute(tool.name(), Map.of("size", 2.5), SCOPE));
        assertThrows(RuntimeException.class, () -> registry.execute(tool.name(), Map.of("size", 9), SCOPE));
        assertThrows(RuntimeException.class, () -> registry.execute(tool.name(), Map.of("size", 2, "id", 5), SCOPE));
        assertThrows(IllegalArgumentException.class, () -> registry.execute(tool.name(), Map.of("size", 2), ToolExecutionContext.of(1L)));
        assertEquals(0, calls.get());
        var result = (AgentToolOutput) registry.execute(tool.name(), Map.of("size", 2), SCOPE);
        assertEquals(List.of(2), result.modelData());
        assertThrows(IllegalArgumentException.class, () -> registry.execute(tool.name(), Map.of("size", 2), SCOPE));
        assertEquals(1, calls.get());
    }

    /** 用 record 构造器表达业务工具的参数范围。 */
    private record PageArgument(int size) {
        private PageArgument {
            if (size < 1 || size > 5) throw new IllegalArgumentException("只允许查询 1 至 5 项");
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void executesTwoToolsAndRecordsOnlySafeAuditData(CapturedOutput console) {
        seedPersistence();
        var stateTool = new SampleTool("read_state", scope -> new AgentToolOutput(
                Map.of("records", List.of()), PRIVATE_VALUE, "未发现记录"));
        var settingsTool = new SampleTool("read_settings", scope -> new AgentToolOutput(
                Map.of("matchingCount", 2), "config-snapshot", "已有两项配置"));
        when(llm.chatForDecision(any(), eq(model), any(), any(), any(Duration.class))).thenAnswer(invocation -> {
            String prompt = invocation.<ChatRequest>getArgument(0).getContent();
            assertTrue(prompt.contains("read_state"));
            assertTrue(prompt.contains("read_settings"));
            assertFalse(prompt.contains("sql_query"));
            assertFalse(prompt.contains(PRIVATE_VALUE));
            if (prompt.contains("matchingCount")) {
                return response("{\"action\":\"final\",\"answer\":\"private-answer\"}");
            }
            return decision(prompt.contains("records") ? "read_settings" : "read_state");
        });

        var result = runtime.run(request(SCOPE, stateTool, settingsTool));
        assertEquals("SUCCEEDED", result.status());
        assertEquals(47L, result.runId());
        assertEquals("private-answer", result.answer());
        assertEquals(List.of("read_state", "read_settings"),
                result.observations().stream().map(item -> item.toolName()).toList());
        assertEquals(PRIVATE_VALUE, result.observations().getFirst().value());

        var run = ArgumentCaptor.forClass(AiAgentRun.class);
        verify(runs).insert(run.capture());
        assertEquals(33L, run.getValue().getAgentId());
        assertEquals(SCOPE.tenantId(), run.getValue().getTenantId());
        assertEquals("BUSINESS", run.getValue().getTriggerType());
        assertEquals("样例核对", run.getValue().getInputSummary());
        assertNull(run.getValue().getFinalAnswer());
        var step = ArgumentCaptor.forClass(AiAgentRunStep.class);
        verify(steps, atLeastOnce()).insert(step.capture());
        var audit = step.getAllValues().stream().map(AiAgentRunStep::getStepOutput).toList().toString();
        assertTrue(audit.contains("已有两项配置"));
        assertTrue(console.getAll().contains("Agent 编排开始 runId=47 agentCode=" + CODE));
        assertTrue(console.getAll().contains("tool=read_state event=TOOL_RESULT"));
        assertTrue(console.getAll().contains("Agent 编排结束 runId=47 agentCode=" + CODE + " status=SUCCEEDED"));
        for (String privateData : List.of("private-answer", PRIVATE_INPUT, PRIVATE_VALUE, "matchingCount")) {
            assertFalse(audit.contains(privateData));
            assertFalse(console.getAll().contains(privateData));
        }
        verifyNoInteractions(checkpoints, todos);
    }

    @Test
    void rejectsNativeDecisionForToolExcludedByGlobalConfig() {
        seedPersistence();
        var config = businessConfig();
        config.setSkillBindings(List.of("evidence-check@1"));
        config.setAllowedTools("[\"read_state\"]");
        when(configs.selectOne(any())).thenReturn(config);
        when(nativeTools.enabled(model)).thenReturn(true);
        when(nativeTools.call(any(), eq(model), any(), isNull(), any(), any(Duration.class))).thenAnswer(invocation -> {
            ChatRequest request = invocation.getArgument(0);
            assertTrue(request.getMessages().getFirst().getContent().contains("【证据核对】"));
            assertFalse(request.getContent().contains("【证据核对】"));
            ToolRegistry registry = invocation.getArgument(2);
            assertTrue(registry.isAllowed("read_state", null));
            assertFalse(registry.isAllowed("read_settings", null));
            assertFalse(registry.isAllowed("sql_query", null));
            return decision("read_settings");
        });
        Function<ToolExecutionContext, AgentToolOutput> forbidden = scope -> {
            throw new AssertionError("越权决策不得执行工具");
        };
        var result = runtime.run(request(SCOPE, new SampleTool("read_state", forbidden),
                new SampleTool("read_settings", forbidden)));
        assertEquals("FAILED", result.status());
        assertEquals(47L, result.runId());
        assertTrue(result.observations().isEmpty());
        verifyNoInteractions(llm, checkpoints, todos);
    }

    @Test
    void unsupportedNativeToolsFallbackWithinRemainingBudget() {
        seedPersistence();
        when(nativeTools.enabled(model)).thenReturn(true);
        when(nativeTools.call(any(), eq(model), any(), isNull(), any(), any(Duration.class)))
                .thenThrow(new NativeToolCalling.ToolsUnsupportedException("模型不支持工具", null));
        when(llm.chatForDecision(any(), eq(model), any(), any(), any(Duration.class)))
                .thenReturn(response("{\"action\":\"final\",\"answer\":\"confirmed\"}"));
        var tool = new SampleTool("read_state", scope -> { throw new AssertionError("模型已给出最终答案"); });

        var result = runtime.run(request(SCOPE, tool));

        assertEquals("SUCCEEDED", result.status());
        assertEquals("confirmed", result.answer());
        verify(llm).chatForDecision(any(), eq(model), any(), any(), any(Duration.class));
    }

    @Test
    void expiredNativeDecisionEndsRunWithoutJsonFallback() {
        seedPersistence();
        var config = businessConfig();
        config.setTimeoutSeconds(1);
        when(configs.selectOne(any())).thenReturn(config);
        when(nativeTools.enabled(model)).thenReturn(true);
        when(nativeTools.call(any(), eq(model), any(), isNull(), any(), any(Duration.class))).thenAnswer(invocation -> {
            Thread.sleep(invocation.<Duration>getArgument(5));
            throw new IllegalStateException("Timeout on blocking read");
        });
        var tool = new SampleTool("read_state", scope -> { throw new AssertionError("超时后不得执行工具"); });

        var result = runtime.run(request(SCOPE, tool));

        assertEquals("FAILED", result.status());
        var stored = ArgumentCaptor.forClass(AiAgentRun.class);
        verify(runs).insert(stored.capture());
        assertEquals("Agent 运行超时", stored.getValue().getErrorMsg());
        verifyNoInteractions(llm, checkpoints, todos);
    }

    @Test
    void cancelsExpiredToolWithoutPublishingLateEvidence() throws InterruptedException {
        seedPersistence();
        var config = businessConfig();
        config.setMaxSteps(1);
        config.setTimeoutSeconds(1);
        when(configs.selectOne(any())).thenReturn(config);
        when(llm.chatForDecision(any(), eq(model), any(), any(), any(Duration.class)))
                .thenReturn(decision("read_state"));
        var interrupted = new CountDownLatch(1);
        var blocker = new CountDownLatch(1);
        var tool = new SampleTool("read_state", scope -> {
            try {
                blocker.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return new AgentToolOutput(Map.of("late", true), PRIVATE_VALUE, "迟到结果");
        });

        var result = runtime.run(request(SCOPE, tool));
        assertEquals("FAILED", result.status());
        assertEquals(47L, result.runId());
        assertTrue(result.observations().isEmpty());
        assertTrue(interrupted.await(1, TimeUnit.SECONDS));
        verifyNoInteractions(checkpoints, todos);
    }

    @Test
    void reusesGlobalConfigAcrossTenantsAndAuditsTheirRunsSeparately() {
        seedPersistence();
        when(llm.chatForDecision(any(), eq(model), any(), any(), any(Duration.class)))
                .thenReturn(response("{\"action\":\"final\",\"answer\":\"confirmed\"}"));

        assertEquals("SUCCEEDED", runtime.run(request(SCOPE)).status());
        var otherScope = new ToolExecutionContext(8L, 4L, SCOPE.source(), "review", "42");
        TenantContextHolder.setTenantId(otherScope.tenantId());
        assertEquals("SUCCEEDED", runtime.run(request(otherScope)).status());

        verify(configs, never()).insert(any(AiAgentConfig.class));
        var run = ArgumentCaptor.forClass(AiAgentRun.class);
        verify(runs, times(2)).insert(run.capture());
        assertEquals(List.of(33L, 33L), run.getAllValues().stream().map(AiAgentRun::getAgentId).toList());
        assertEquals(List.of(3L, 4L), run.getAllValues().stream().map(AiAgentRun::getTenantId).toList());
    }

    @Test
    void rejectsTenantSourceAndToolSpoofingBeforePersistence() {
        when(configs.selectOne(any())).thenReturn(businessConfig());
        var tool = new SampleTool("read_state", scope -> null);
        var wrongTenant = new ToolExecutionContext(8L, 4L, SCOPE.source(), "review", "35");
        var wrongUser = new ToolExecutionContext(9L, 3L, SCOPE.source(), "review", "35");
        var wrongSource = new ToolExecutionContext(8L, 3L, "conversation", "review", "35");
        for (var scope : List.of(wrongTenant, wrongUser, wrongSource)) {
            assertEquals(403, assertThrows(BusinessException.class, () -> runtime.run(request(scope, tool))).getCode());
        }
        assertEquals(403, assertThrows(BusinessException.class,
                () -> runtime.run(request(SCOPE, tool, tool))).getCode());
        assertEquals(403, assertThrows(BusinessException.class, () -> runner.runStream(
                businessConfig(), null, SCOPE.userId(), "CONVERSATION", "test", List.of(), event -> {})).getCode());
        verifyNoInteractions(runs);
    }

    @Test
    void builtInAssistantAnswersStandaloneCapabilityQuestionFromItsToolRegistry() {
        seedPersistence();
        var config = chatAssistant();
        var events = new ArrayList<AgentEvents.AgentEvent>();
        var run = runner.runStream(config, null, 8L, "CONVERSATION", "请问，你能做什么？", List.of(), events::add);

        assertEquals("SUCCEEDED", run.getStatus());
        assertFalse(run.getFinalAnswer().contains("你已上传"));
        assertFalse(run.getFinalAnswer().contains("读取当前记录的证据"));
        assertFalse(run.getFinalAnswer().contains("专属检索"));
        assertTrue(runner.runStream(config, null, 9L, "CONVERSATION", "你有哪些工具？", List.of(),
                event -> {}).getFinalAnswer().contains("专属检索"));
        assertTrue(events.stream().anyMatch(e -> "能力说明".equals(e.name())));
        verifyNoInteractions(llm, nativeTools);
    }

    @Test
    void firstDecisionDeltaIncludesTimeSpentBeforeProtocolFallback() {
        seedPersistence();
        when(nativeTools.enabled(model)).thenReturn(true);
        when(nativeTools.call(any(), eq(model), any(), isNull(), any(), any(Duration.class))).thenAnswer(call -> {
            Thread.sleep(25);
            throw new NativeToolCalling.ToolsUnsupportedException("端点不支持工具", null);
        });
        when(llm.chatForDecision(any(), eq(model), any(), any())).thenAnswer(call -> {
            call.<Consumer<String>>getArgument(2).accept("首个正文片段");
            return response("{\"action\":\"final\",\"answer\":\"完成\"}");
        });
        var events = new ArrayList<AgentEvents.AgentEvent>();
        var run = runner.runStream(chatAssistant(), null, 8L, "CONVERSATION", "解释采购订单", List.of(), events::add);
        assertEquals("SUCCEEDED", run.getStatus());
        Map<String, Object> timing = events.stream().filter(event -> event.type() == AgentEvents.Type.STEP_END
                && "decision".equals(event.node())).findFirst().orElseThrow().payload();
        long first = (long) timing.get("firstDeltaMs");
        assertTrue(first >= 25 && first <= (long) timing.get("durationMs"));
    }

    @Test
    void scheduledRunAppliesSkillsOncePerProtocolAndDoesNotMutateSharedConfig() {
        seedPersistence();
        var config = chatAssistant();
        var original = config.getSystemPrompt();
        config.setSkillBindings(List.of("incident-analysis@1"));
        var prompts = new ArrayList<String>();
        when(nativeTools.enabled(model)).thenReturn(true);
        when(nativeTools.call(any(), eq(model), any(), isNull(), any(), any(Duration.class))).thenAnswer(call -> {
            prompts.add(call.<ChatRequest>getArgument(0).getContent());
            throw new NativeToolCalling.ToolsUnsupportedException("端点不支持工具", null);
        });
        when(llm.chatForDecision(any(), eq(model), any(), any())).thenAnswer(call -> {
            prompts.add(call.<ChatRequest>getArgument(0).getContent());
            return response("{\"action\":\"final\",\"answer\":\"已核验\"}");
        });
        var run = runner.runStream(config, null, 0L, "SCHEDULED", "例行检查", null, event -> {});
        assertEquals("SUCCEEDED", run.getStatus());
        assertEquals(original, config.getSystemPrompt());
        assertEquals(2, prompts.size());
        for (var prompt : prompts) {
            assertTrue(prompt.contains("【异常归因】"));
            assertEquals(prompt.indexOf("【异常归因】"), prompt.lastIndexOf("【异常归因】"));
        }
    }

    @Test
    void mixedRequestCallsToolAndDecisionSpeedCanBeOverridden() {
        seedPersistence();
        var config = chatAssistant();
        model.setProvider("glm");
        model.setModelCode("GLM-4.7-FlashX");
        model.setThinkingDisabled(0);
        var modes = new ArrayList<Integer>();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(call -> {
            modes.add(call.<AiModelConfig>getArgument(1).getThinkingDisabled());
            return modes.size() == 1 ? response("""
                    {"action":"tool","calls":[{"tool":"document_search","args":{"keyword":"文具"}}]}
                    """) : response("{\"action\":\"final\",\"answer\":\"完成\"}");
        });
        var events = new ArrayList<AgentEvents.AgentEvent>();
        var run = runner.runStream(config, null, 8L, "CONVERSATION", "你能做什么？请检索文具文档", List.of(), events::add);
        assertEquals("SUCCEEDED", run.getStatus());
        assertTrue(events.stream().anyMatch(e -> e.type() == AgentEvents.Type.TOOL_RESULT && "document_search".equals(e.name())
                && "ACCESS_DENIED".equals(e.payload().get("failureCode"))));
        assertEquals(DocumentSearchTool.MISSING, run.getFinalAnswer());

        config.setModelBindings("{\"decision\":{\"modelType\":\"text\",\"fastResponse\":false}}");
        runner.runStream(config, null, 8L, "CONVERSATION", "什么是订单", List.of(), event -> {});
        config.setAgentCode("other-agent");
        config.setModelBindings("{\"decision\":{\"modelType\":\"text\"}}");
        runner.runStream(config, null, 8L, "CONVERSATION", "你能做什么", List.of(), event -> {});
        assertEquals(List.of(1, 1, 0, 0), modes);
        assertEquals(0, model.getThinkingDisabled());
    }

    private static AiAgentConfig chatAssistant() {
        var config = businessConfig();
        config.setAgentCode(ConversationalAssistantGraph.GRAPH_KEY);
        config.setExecutionMode(AiAgentConfig.MODE_LEGACY);
        return config;
    }

    @Test
    void refusesUnconfiguredAgentWithoutCreatingConfigOrRun() {
        assertEquals(403, assertThrows(BusinessException.class, () -> runtime.run(request(SCOPE))).getCode());
        verify(configs, never()).insert(any(AiAgentConfig.class));
        verifyNoInteractions(runs, llm);
    }

    private static AiAgentConfig businessConfig() {
        var config = new AiAgentConfig();
        config.setId(33L);
        config.setAgentCode(CODE);
        config.setAgentName("样例核对");
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        config.setSystemPrompt("根据两种工具返回的证据核对当前记录。");
        config.setModelBindings("{\"decision\":{\"modelType\":\"text\"}}");
        config.setExecutionMode(AiAgentConfig.MODE_BUSINESS);
        config.setAllowedSources("[\"review.view\"]");
        config.setAllowedTools("[\"read_state\",\"read_settings\"]");
        config.setMaxSteps(2);
        config.setToolsPerStep(1);
        config.setTimeoutSeconds(5);
        config.setStatus(1);
        return config;
    }

    private void seedPersistence() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiAgentRun.class);
        when(runs.update(isNull(), any())).thenReturn(1);
        when(configs.selectOne(any())).thenReturn(businessConfig());
        when(runs.insert(any(AiAgentRun.class))).thenAnswer(invocation -> {
            invocation.<AiAgentRun>getArgument(0).setId(47L);
            return 1;
        });
    }

    private static AgentRunRequest request(ToolExecutionContext scope, AgentTool... tools) {
        return new AgentRunRequest(CODE, PRIVATE_INPUT, scope, List.of(tools));
    }

    private static ChatResponse decision(String name) {
        return response("""
                {"action":"tool","calls":[{"tool":"%s","args":{}}]}
                """.formatted(name));
    }

    private static ChatResponse response(String decision) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(decision);
        return response;
    }

    private record SampleTool(String name, Function<ToolExecutionContext, AgentToolOutput> read) implements AgentTool {
        @Override
        public AgentToolDefinition definition() {
            return new AgentToolDefinition(name, "测试证据", "test", AgentToolDefinition.Scope.BUSINESS,
                    Effect.READ, false, "读取当前记录的证据", AgentToolDefinition.objectSchema(Map.of()));
        }

        @Override
        public Object execute(Map<String, Object> args) {
            throw new IllegalArgumentException("缺少服务端范围");
        }

        @Override
        public AgentToolOutput execute(Map<String, Object> args, ToolExecutionContext scope) {
            assertEquals(SCOPE, scope);
            assertEquals(scope.tenantId(), TenantContextHolder.getTenantId());
            assertTrue(Thread.currentThread().isVirtual());
            return read.apply(scope);
        }
    }
}
