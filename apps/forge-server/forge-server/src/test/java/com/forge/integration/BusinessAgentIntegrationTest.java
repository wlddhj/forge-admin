package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.command.AgentOperationWorker;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRuntimeImpl;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentRunService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import com.forge.modules.contract.controller.admin.ContractContractController;
import com.forge.modules.contract.dto.ContractDtos;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.framework.ai.ContractTitleAgent;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.workflow.framework.ai.WorkflowDiagnosisAgentAdapter;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 合同入口、真实编排、租户 SQL、待办事务及重启恢复串测。用确定性模型响应验证业务写入边界。 */
public class BusinessAgentIntegrationTest {
    private static final long OWNER = 9007199254740993L;
    private static final long REQUESTER = 71;
    private static final long TENANT = 7;
    private final TenantProperties tenants = new TenantProperties();
    private final SysUserService users = mock(SysUserService.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final NativeToolCalling nativeTools = mock(NativeToolCalling.class);
    private final SysUser requester = user(REQUESTER);
    private final JsonMapper json;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private AiAgentConfigMapper configs;
    private AiAgentOperationMapper operations;
    private AiAgentRunMapper runs;
    private AiAgentTodoMapper todos;
    private CtContractMapper contracts;
    private ContractTitleAgent agent;
    private WorkflowDiagnosisAgentAdapter diagnosis;
    private AgentCatalog catalog;
    private AgentOperationService commands;
    private ContractContractController controller;
    private AiAgentRunService inbox;
    private long contractId;

    public BusinessAgentIntegrationTest() {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        json = builder.build();
    }

    /** H2 缺少 JSON_CONTAINS。按 MySQL 数字类型比较，能捕获 ID 被 Web 序列化器写成字符串的问题。 */
    public static boolean containsId(String array, String id) {
        if (array == null) { return false; }
        return JsonMapper.shared().readTree(array).valueStream()
                .anyMatch(n -> n.isIntegralNumber() && n.longValue() == Long.parseLong(id));
    }

    @BeforeEach
    void prepare() throws Exception {
        login(REQUESTER, TENANT);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(ds);
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tenants.setIgnoreTables(Set.of("ai_agent_config"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentOperationMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> type : List.of(CtContractMapper.class, AiAgentConfigMapper.class, AiAgentRunMapper.class,
                AiAgentTodoMapper.class, AiAgentRunStepMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        operations = session.getMapper(AiAgentOperationMapper.class);
        contracts = session.getMapper(CtContractMapper.class);
        todos = session.getMapper(AiAgentTodoMapper.class);
        runs = session.getMapper(AiAgentRunMapper.class);
        configs = session.getMapper(AiAgentConfigMapper.class);
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        agent = spy(new ContractTitleAgent(contracts, users));
        var beans = new StaticListableBeanFactory();
        diagnosis = new WorkflowDiagnosisAgentAdapter(beans.getBeanProvider(AgentRuntime.class));
        catalog = new AgentCatalog(List.of(agent, diagnosis), configs, json);
        catalog.run(null);
        commands = transactional(new AgentOperationService(operations, runs, todos));
        inbox = transactional(new AiAgentRunServiceImpl(runs, steps, todos, null, null, null, commands, tenants));
        var runner = graph(configs, steps);
        var runtime = new AgentRuntimeImpl(configs, runner, tenants, json, catalog, commands);
        beans.addBean("runtime", runtime);
        controller = new ContractContractController(null, agent, runtime);
        when(users.getById(REQUESTER)).thenReturn(requester);
        when(users.getById(OWNER)).thenReturn(user(OWNER));
        when(users.getUserPermissionCodes(requester)).thenReturn(List.of("contract:contract:update"));
        var draft = new CtContract();
        draft.setTitle("原合同");
        draft.setCreateBy(OWNER);
        draft.setTemplateId(1L);
        draft.setTemplateVersionId(1L);
        contracts.insert(draft);
        contractId = draft.getId();
    }

    private AgentGraphRunner graph(AiAgentConfigMapper configs, AiAgentRunStepMapper steps) {
        var props = new AgentProperties();
        var parser = new DecisionJsonParser(json);
        var multimodal = new MultimodalSupport(llm, parser, props, new LocalCaches(), mock(AiMetrics.class));
        var module = new AiModuleConfig();
        var graph = new ConversationalAssistantGraph(llm, json, parser, multimodal, mock(TableSchemaInspector.class),
                mock(TableColumnSchemaCache.class), new PromptBudgeter(props), nativeTools,
                Runnable::run, Runnable::run, new ToolParallelExecutor(Runnable::run, Runnable::run, json), module);
        var models = mock(AiModelConfigMapper.class);
        var model = new AiModelConfig();
        model.setId(9L);
        model.setStatus(1);
        model.setModelType("text");
        model.setModelName("验收模型");
        model.setProvider("glm");
        model.setModelCode("GLM-4.7-FlashX");
        model.setThinkingDisabled(0);
        when(models.selectOne(any())).thenReturn(model);
        return new AgentGraphRunner(new AgentGraphRegistry(List.of(graph)), new ToolRegistry(List.of()), props,
                null, configs, runs, steps, todos, null, models, null, null, json, null, new AiModelResolver(models, module));
    }

    private <T> T transactional(T target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(tx.getTransactionManager());
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(interceptor);
        @SuppressWarnings("unchecked") T managed = (T) proxy.getProxy();
        return managed;
    }

    private static SysUser user(long id) {
        var user = new SysUser();
        user.setId(id);
        user.setStatus(1);
        user.setTenantId(TENANT);
        return user;
    }

    private void login(long id, long tenant, String... permissions) {
        TenantContextHolder.setTenantId(tenant);
        var user = new UserContext();
        user.setUserId(id);
        user.setTenantId(tenant);
        user.setUsername("测试用户");
        UserContext.set(user);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("account", null, permissions));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
        if (jdbc != null) { jdbc.execute("SHUTDOWN"); }
    }

    private ChatResponse response(Map<String, Object> decision) {
        return response(json.writeValueAsString(decision));
    }

    private ChatResponse response(String content) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(content);
        return response;
    }

    private ContractDtos.TitleProposalResponse propose(String answer) {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(response(answer));
        return controller.proposeTitle(contractId).getData();
    }

    private AiAgentTodo pending() {
        var result = propose("{\"title\":\"采购合同\"}");
        assertEquals("WAITING_APPROVAL", result.status());
        var todo = todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId()));
        assertTrue(todo.getContent().contains("原合同"));
        assertTrue(todo.getContent().contains("采购合同"));
        return todo;
    }

    private AgentOperationWorker newWorker() {
        return new AgentOperationWorker(operations, commands, catalog, tx);
    }

    private String title() { return contracts.selectById(contractId).getTitle(); }

    private void approve(AiAgentTodo todo) {
        login(OWNER, TENANT);
        inbox.handleTodo(todo.getId(), true, "同意");
    }

    @Test
    void onlyAssignedCreatorCanApproveAndConcurrentWorkersApplyOnce() throws Exception {
        var todo = pending();
        login(REQUESTER, TENANT, "ai:agent:approve");
        assertEquals(0L, inbox.pageTodos("PENDING", 1, 10, false).get("total"));
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        login(OWNER, TENANT + 1);
        assertEquals(0L, inbox.pageTodos("PENDING", 1, 10, true).get("total"));
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        login(OWNER, TENANT);
        assertEquals(1L, inbox.pageTodos("PENDING", 1, 10, true).get("total"));
        approve(todo);
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        assertEquals("READY", operations.selectById(todo.getRunId()).getStatus());
        assertNull(runs.selectById(todo.getRunId()).getFinalAnswer());
        assertEquals("原合同", title());
        // 使用两个全新 worker 同时扫描已提交任务，模拟审批进程退出后被两个节点接管。
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> { start.await(); newWorker().recover(); return null; });
            var second = pool.submit(() -> { start.await(); newWorker().recover(); return null; });
            start.countDown();
            first.get();
            second.get();
        }
        newWorker().recover();
        assertEquals("采购合同", title());
        assertEquals("DONE", operations.selectById(todo.getRunId()).getStatus());
        var finished = runs.selectById(todo.getRunId());
        assertEquals("SUCCEEDED", finished.getStatus());
        assertEquals("合同草稿标题已更新并核验", finished.getFinalAnswer());
        var records = (List<?>) inbox.pageTodos("APPROVED", 1, 10, true).get("records");
        assertEquals("SUCCEEDED", ((AiAgentTodo) records.getFirst()).getRunStatus());
        verify(agent, times(1)).execute(eq(todo.getRunId()), any(), any(), eq(OWNER));
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        var model = ArgumentCaptor.forClass(AiModelConfig.class);
        verify(llm).chatForDecision(prompt.capture(), model.capture(), any(), any(), any(Duration.class));
        assertEquals(1, model.getValue().getThinkingDisabled());
        assertEquals("原合同", prompt.getValue().getContent());
        var instructions = prompt.getValue().getMessages().getFirst();
        assertEquals("system", instructions.getRole());
        assertTrue(instructions.getContent().contains("JSON Schema"));
        assertTrue(instructions.getContent().contains("\"title\""));
        verifyNoInteractions(nativeTools);
    }

    @Test
    void unchangedTitleCompletesWithoutCommandOrTodo() {
        for (String original : List.of("原合同", "　原合同 ")) {
            jdbc.update("UPDATE ct_contract SET title = ? WHERE id = ?", original, contractId);
            var result = propose("{\"title\":\"原合同\"}");

            assertEquals("SUCCEEDED", result.status());
            var run = runs.selectById(result.runId());
            assertEquals("SUCCEEDED", run.getStatus());
            assertEquals("业务已确认无需变更", run.getFinalAnswer());
            assertNotNull(run.getEndTime());
            assertNull(operations.selectById(result.runId()));
            assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
            assertEquals(original, title());
        }
    }

    @Test
    void matchingSuggestionForStaleDraftCannotReportSuccess() {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            jdbc.update("UPDATE ct_contract SET title = ? WHERE id = ?", "人工修订", contractId);
            return response("{\"title\":\"原合同\"}");
        });

        var result = controller.proposeTitle(contractId).getData();
        assertEquals("FAILED", result.status());
        assertNull(operations.selectById(result.runId()));
        assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        assertEquals("人工修订", title());
    }

    @Test
    void modelTimeoutRecordsReasonWithoutCreatingApproval() {
        var timeout = new ChatResponse();
        timeout.setSuccess(false);
        timeout.setErrorCode("TIMEOUT");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(timeout);

        var result = controller.proposeTitle(contractId).getData();
        assertEquals("FAILED", result.status());
        assertEquals("Agent 运行超时", runs.selectById(result.runId()).getErrorMsg());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE run_id = ? "
                + "AND node_name = 'decision' AND status = 'FAILED' AND model_id = 9", Integer.class, result.runId()));
        assertNull(operations.selectById(result.runId()));
        assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        assertEquals("原合同", title());
        verify(llm).chatForDecision(any(), any(), any(), any(), any(Duration.class));
        verifyNoInteractions(nativeTools);
    }

    @Test
    void workflowReadsScopedEvidenceAndUsesTheSameTypedRuntime() {
        var scope = new InstanceDiagnosisAgent.Scope(REQUESTER, TENANT, "42");
        var evidence = new InstanceDiagnosisAgent.Evidence(Map.of("reference", "D1"), "领域证据", "一条失败投递");
        var access = new InstanceDiagnosisAgent.EvidenceAccess(tool -> evidence, (conclusion, observations) ->
                observations.size() == 1 && observations.getFirst().evidence().equals(evidence)
                        && conclusion.references().equals(List.of("D1")) ? "已核验终态投递结果" : null);
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "TERMINAL_DELIVERIES", "args", Map.of()))));
        var valid = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D1\"]}"));
        var unsupported = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D9\"]}"));
        var invalid = response(Map.of("action", "final", "answer", "{}"));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(read, valid, read, invalid, read, unsupported, valid);
        var success = diagnosis.investigate(scope, access);
        assertEquals(InstanceDiagnosisAgent.Focus.DELIVERY_FAILED, success.conclusion().focus());
        assertEquals(List.of("D1"), success.conclusion().references());
        var completed = runs.selectById(success.runId());
        assertEquals("SUCCEEDED", completed.getStatus());
        assertEquals("已核验终态投递结果", completed.getFinalAnswer());
        for (String reason : List.of("模型输出结构校验失败", "模型结论未满足业务完成条件")) {
            var fallback = diagnosis.investigate(scope, access);
            assertNull(fallback.conclusion());
            assertEquals(evidence, fallback.observations().getFirst().evidence());
            var rejected = runs.selectById(fallback.runId());
            assertEquals("INVALID_OUTPUT", rejected.getStatus());
            assertEquals(reason, rejected.getErrorMsg());
            assertNull(rejected.getFinalAnswer());
        }
        var noEvidence = diagnosis.investigate(scope, access);
        assertTrue(noEvidence.observations().isEmpty());
        assertNull(noEvidence.conclusion());
        assertEquals("INVALID_OUTPUT", runs.selectById(noEvidence.runId()).getStatus());
        var models = ArgumentCaptor.forClass(AiModelConfig.class);
        verify(llm, times(7)).chatForDecision(any(), models.capture(), any(), any(), any(Duration.class));
        assertTrue(models.getAllValues().stream().allMatch(model -> model.getThinkingDisabled() == 0));
    }

    @Test
    void rejectsWithoutExecuting() {
        var todo = pending();
        login(OWNER, TENANT);
        inbox.handleTodo(todo.getId(), false, "保留原标题");
        newWorker().recover();
        assertEquals("REJECTED", operations.selectById(todo.getRunId()).getStatus());
        assertEquals("CANCELLED", runs.selectById(todo.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void rechecksDraftSnapshotAndRequesterPermission() {
        var stale = pending();
        approve(stale);
        jdbc.update("UPDATE ct_contract SET remark = '人工修订' WHERE id = ?", contractId);
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(stale.getRunId()).getStatus());
        login(REQUESTER, TENANT);
        var revoked = pending();
        approve(revoked);
        when(users.getUserPermissionCodes(requester)).thenReturn(List.of());
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(revoked.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void rollsBackDomainWriteAndRetriesFrozenCommand() {
        var todo = pending();
        approve(todo);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("模拟业务写入后事务中断");
        }).doCallRealMethod().when(agent).execute(eq(todo.getRunId()), any(), any(), eq(OWNER));
        newWorker().recover();
        assertEquals("原合同", title());
        assertEquals("READY", operations.selectById(todo.getRunId()).getStatus());
        assertNull(runs.selectById(todo.getRunId()).getFinalAnswer());
        assertEquals(1, operations.selectById(todo.getRunId()).getAttempts());
        jdbc.update("UPDATE ai_agent_operation SET next_attempt = '2000-01-01' WHERE run_id = ?", todo.getRunId());
        newWorker().recover();
        assertEquals("采购合同", title());
        assertEquals("SUCCEEDED", runs.selectById(todo.getRunId()).getStatus());
        verify(llm, times(1)).chatForDecision(any(), any(), any(), any(), any(Duration.class));
    }

    @Test
    void toolCatalogExposesWorkflowDefinitionsAndEmptyContractScope() {
        var configService = new AiAgentConfigServiceImpl(configs, json, tenants, catalog);
        var tools = new AgentToolCatalogService(new ToolRegistry(List.of()), catalog, configService, json);

        var directory = tools.list();
        assertEquals(List.of("CALLBACK_SUBSCRIPTIONS", "TERMINAL_DELIVERIES"),
                directory.stream().map(tool -> tool.definition().code()).toList());
        assertTrue(directory.stream().allMatch(tool -> tool.agents().getFirst().code().equals(diagnosis.spec().code())));
        var title = configService.listAll().stream().filter(config -> agent.spec().code().equals(config.getAgentCode())).findFirst().orElseThrow();
        assertTrue(tools.get(title.getId()).tools().isEmpty());
    }

    @Test
    void registrationPreservesAdminSettingsAndRestoresDeclaredTools() {
        var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getAgentCode, agent.spec().code()));
        var service = new AiAgentConfigServiceImpl(configs, json, tenants, catalog);
        UserContext.get().setAccountType(2);
        var invalid = new AiAgentConfig();
        invalid.setAllowedTools("[\"sql_query\"]");
        assertThrows(BusinessException.class, () -> service.update(config.getId(), invalid));
        var budget = new AiAgentConfig();
        budget.setMaxSteps(agent.spec().maxSteps() + 1);
        assertThrows(BusinessException.class, () -> service.update(config.getId(), budget));
        var update = new AiAgentConfig();
        update.setSystemPrompt("保留现有业务提示词");
        update.setTimeoutSeconds(8);
        service.update(config.getId(), update);
        jdbc.update("UPDATE ai_agent_config SET allowed_tools = ? WHERE id = ?", "[\"old_tool\"]", config.getId());
        catalog.run(null);
        var refreshed = configs.selectById(config.getId());
        assertEquals("保留现有业务提示词", refreshed.getSystemPrompt());
        assertEquals(8, refreshed.getTimeoutSeconds());
        assertTrue(json.readTree(refreshed.getAllowedTools()).isEmpty());
    }

    @Test
    void incompatibleCommandVersionCannotWrite() {
        var todo = pending();
        approve(todo);
        jdbc.update("UPDATE ai_agent_operation SET command_version = 42 WHERE run_id = ?", todo.getRunId());
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(todo.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void fencedModelTitleCreatesApprovalForDraftCreator() {
        String answer = """
                ```json
                {
                  "title": "春季办公室文具采购合同"
                }
                ```
                """;
        var result = propose(answer);

        assertEquals("WAITING_APPROVAL", result.status());
        var todo = todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId()));
        assertTrue(todo.getContent().contains("春季办公室文具采购合同"));
        assertEquals("原合同", title());
        approve(todo);
        newWorker().recover();
        assertEquals("春季办公室文具采购合同", title());
    }

    @Test
    void invalidResultCannotCreateCommandOrTodo() {
        String fenced = "```json\n{\"title\":\"建议\"}\n```";
        for (String invalid : List.of("{\"title\":17}", "{\"title\":\"建议\",\"owner\":2}", "{\"title\":\" \"}",
                "```json\n{\"title\":17}\n```", "```json\n{\"title\":\"建议\",\"owner\":2}\n```",
                fenced + "\n" + fenced, fenced + "\n说明", "标题如下：\n" + fenced)) {
            var result = propose(invalid);
            assertEquals("INVALID_OUTPUT", result.status());
            assertEquals("INVALID_OUTPUT", runs.selectById(result.runId()).getStatus());
            assertNull(operations.selectById(result.runId()));
            assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        }
    }
}
