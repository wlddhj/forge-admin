package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.bot.BotQueue;
import com.forge.modules.ai.agent.bot.BotSchedule;
import com.forge.modules.ai.agent.bot.BotService;
import com.forge.modules.ai.agent.bot.BotWorker;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRunLifecycle;
import com.forge.modules.ai.agent.kernel.AgentRuntimeImpl;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.controller.admin.AiBotController;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Job;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Switch;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogAgent;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogTool;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import tools.jackson.databind.json.JsonMapper;

/** 使用真实租户拦截、工作流统计、Agent 图、调度队列和事务代理，外部模型及账号数据用测试替身。 */
class BotPilotIntegrationTest {
    private static final long TENANT = 7L;
    private static final long REQUESTER = 71L;
    private static final String CODE = "workflow-backlog-inspection";
    private static final List<String> PERMISSIONS = List.of("ai:bot:query", "ai:bot:edit", "ai:bot:run",
            "ai:bot:toggle", "ai:agent:run", "workflow:instance:list");
    private final TenantProperties tenants = new TenantProperties();
    private final SysUserService users = mock(SysUserService.class);
    private final UserAuthCacheService auth = mock(UserAuthCacheService.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final NativeToolCalling nativeTools = mock(NativeToolCalling.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final BotSchedule clock = spy(new BotSchedule());
    private LocalDateTime now = LocalDateTime.of(2026, 12, 16, 8, 59);
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private AgentSkillCatalog skills;
    private AiAgentRunMapper runs;
    private AiAgentTodoMapper todos;
    private BotQueue queue;
    private BotService service;
    private BotWorker worker;
    private AiBotController api;
    private AiBotExecutionMapper executions;
    private long id;

    @BeforeEach
    void setup() throws Exception {
        login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new));
        doAnswer(ignored -> now).when(clock).now();
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("bot-pilot-h2.sql")).execute(ds);
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill", "ai_skill_version", "ai_skill_audit"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(new MybatisPlusConfig(null).metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiBotMapper.xml"),
                new ClassPathResource("mapper/ai/AiBotExecutionMapper.xml"),
                new ClassPathResource("mapper/workflow/WfInstanceQueryMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> mapper : List.of(AiAgentConfigMapper.class, AiAgentRunMapper.class, AiAgentTodoMapper.class,
                AiAgentRunStepMapper.class, AiAgentAccessMapper.class, AiSkillVersionMapper.class, AiSkillGrantMapper.class,
                AiTenantSkillBindingMapper.class, AiTenantSkillVersionMapper.class)) {
            session.getConfiguration().addMapper(mapper);
        }
        var bots = session.getMapper(AiBotMapper.class);
        executions = session.getMapper(AiBotExecutionMapper.class);
        var configs = session.getMapper(AiAgentConfigMapper.class);
        runs = session.getMapper(AiAgentRunMapper.class);
        todos = session.getMapper(AiAgentTodoMapper.class);
        var versions = session.getMapper(AiSkillVersionMapper.class);
        skills = new AgentSkillCatalog(versions, new TenantSkillCatalog(versions,
                session.getMapper(AiTenantSkillVersionMapper.class), session.getMapper(AiSkillGrantMapper.class),
                session.getMapper(AiTenantSkillBindingMapper.class), tenants, json));
        var backlog = new WorkflowBacklogTool(session.getMapper(WfInstanceQueryMapper.class));
        var catalog = new AgentCatalog(List.of(new WorkflowBacklogAgent(backlog)), configs, json);
        catalog.run(null);
        var owner = user(REQUESTER);
        when(users.getById(REQUESTER)).thenReturn(owner);
        when(auth.loadFresh(owner)).thenReturn(CachedUserAuth.builder().userId(REQUESTER).tenantId(TENANT)
                .username("巡检人").accountType(1).permissionCodes(PERMISSIONS).build());
        var callers = new AssistantToolAccess(new AgentTaskActor(users, auth, tenants), tenants);
        var policy = new AgentAccessPolicy(session.getMapper(AiAgentAccessMapper.class), null, null, tenants, callers);
        var tools = new ToolRegistry(List.of(backlog), null, callers, policy);
        // 模拟应用启动时的统一目录注册，通用助手和业务工具的编码及安全范围不可冲突。
        var directory = new AgentToolCatalogService(tools, catalog, mock(AiAgentConfigService.class), json);
        assertEquals("bot_workflow_backlog", directory.candidates(configs.selectList(null).getFirst()).getFirst().code());
        var access = new BotAccess(tenants, mock(TenantApi.class), bots, configs, catalog, policy, callers);
        var runtime = new AgentRuntimeImpl(configs, graph(configs, session.getMapper(AiAgentRunStepMapper.class), tools),
                tenants, json, catalog, null);
        queue = transactional(new BotQueue(access, clock, bots, executions));
        service = transactional(new BotService(access, clock, queue, bots, executions));
        worker = new BotWorker(bots, executions, clock, queue, access, runtime, Runnable::run);
        var secured = new ProxyFactory(new AiBotController(service, queue, access));
        secured.setProxyTargetClass(true);
        secured.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiBotController) secured.getProxy();
        id = api.create(settings(0, 2)).getData();
    }

    private Settings settings(int revision, int limit) {
        return new Settings("流程巡检", CODE, "09:00", 1, "22:00", "08:00", limit, revision);
    }

    private Execution last() {
        return api.history(id, 1, 20).getData().getList().getFirst();
    }

    private Job job() {
        return api.list("", "", 1, 20).getData().getList().getFirst();
    }

    private void decisions(long peak, String next) {
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "bot_workflow_backlog", "args", Map.of()))));
        var answer = response(Map.of("action", "final", "answer", json.writeValueAsString(Map.of("peak", peak, "next", next))));
        var count = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            ChatRequest input = call.getArgument(0);
            assertFalse(input.getContent().contains("采购审批"));
            assertFalse(input.getContent().contains("乙租户"));
            assertFalse(input.getContent().contains("document_search"));
            return count.incrementAndGet() % 2 == 1 ? read : answer;
        });
    }

    @Test
    void scheduleUsesRealWorkflowScopeAndKeepsTheVerifiedDraftPrivate() {
        jdbc.update("INSERT INTO flw_process VALUES (1,7,'buy','采购审批'),(2,8,'other','乙租户')");
        // 避开 DATETIME 四舍五入到下一秒造成的统计上界抖动。
        var recent = LocalDateTime.now().minusHours(1);
        jdbc.update("INSERT INTO flw_instance VALUES (11,7,1,?),(12,8,2,?),(13,7,1,?)",
                recent, recent, recent.minusDays(9));
        assertEquals("PAUSED", job().state());
        assertEquals(CODE, api.templates().getData().getFirst().code());
        api.toggle(id, new Switch(1, true));
        assertEquals(now.plusMinutes(1), job().nextFireTime());
        now = now.plusMinutes(1);
        decisions(1, "CHECK_OLDEST");
        worker.poll();
        worker.poll();
        var result = last();
        assertEquals("SUCCEEDED", result.state(), result.message());
        assertEquals("SCHEDULE", result.triggerType());
        assertEquals("USED", result.budgetState());
        assertEquals(1, job().occupied());
        assertEquals(1, api.history(id, 1, 20).getData().getTotal());
        var draft = api.draft(id, result.id()).getData();
        assertTrue(draft.contains("采购审批") && draft.contains("1 件") && !draft.contains("乙租户"));
        var run = runs.selectById(result.runId());
        assertEquals("SUCCEEDED", run.getStatus());
        assertFalse(run.getFinalAnswer().contains("采购审批"));
        assertTrue(run.getExecutionProfile().contains("inspect"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE tool_name='bot_workflow_backlog'", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_todo", Integer.class));
        assertEquals(REQUESTER, UserContext.getCurrentUserId());
        when(users.getById(REQUESTER)).thenReturn(null);
        assertThrows(BusinessException.class, () -> api.draft(id, result.id()));
    }


    @Test
    void midnightSilenceMissedSlotsAndBudgetAreCheckedOnEveryCycle() {
        now = now.withHour(21);
        api.toggle(id, new Switch(1, true));
        now = now.plusDays(1).withHour(22).withMinute(0);
        worker.poll();
        assertEquals("SKIPPED", last().state());
        assertEquals(now, last().windowTime());
        assertEquals(now.plusHours(1), job().nextFireTime());
        now = now.plusHours(9);
        worker.poll();
        assertEquals("SKIPPED", last().state());
        assertEquals(0, job().occupied());
        verifyNoInteractions(llm);
        now = now.plusHours(1);
        decisions(0, "MONITOR");
        worker.poll();
        assertTrue(api.draft(id, last().id()).getData().contains("未发现"));
        assertEquals(last().id(), api.trial(id, new Version(2)).getData());
        now = now.plusHours(1);
        worker.poll();
        assertEquals(2, job().occupied());
        now = now.plusHours(1);
        worker.poll();
        assertEquals("SKIPPED", last().state());
        assertTrue(last().message().contains("额度"));
        now = now.plusMinutes(1);
        assertThrows(BusinessException.class, () -> api.trial(id, new Version(2)));
        now = now.plusDays(1);
        assertEquals(0, job().occupied());
        worker.poll();
        assertEquals("SUCCEEDED", last().state());
    }

    @Test
    void cancellationDuringFirstDecisionPreventsModelFormatRetry() {
        var attempts = new AtomicInteger();
        long ticket = queue.manual(id, 1, null);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            attempts.incrementAndGet();
            // 模拟另一请求在首轮模型响应到达前完成取消，格式错误原本会触发第二次请求。
            var previous = UserContext.get();
            try {
                var user = new UserContext();
                user.setUserId(REQUESTER);
                user.setTenantId(TENANT);
                UserContext.set(user);
                AgentApprovalQueue.withTenant(TENANT, () -> {
                    queue.cancel(id, ticket);
                    return null;
                });
            } finally {
                if (previous == null) UserContext.clear();
                else UserContext.set(previous);
            }
            return response("格式错误");
        });
        worker.poll();
        assertEquals(1, attempts.get());
        assertEquals("CANCELLED", last().state());
        assertEquals("USED", last().budgetState());
        assertNull(executions.selectById(ticket).getDraft());
    }

    @Test
    void invalidEvidenceCostsOneAttemptAndRetryIsIdempotent() {
        decisions(3, "CHECK_OLDEST");
        var first = queue.manual(id, 1, null);
        assertEquals(first, queue.manual(id, 1, null));
        worker.poll();
        assertEquals("FAILED", last().state());
        assertEquals("USED", last().budgetState());
        assertThrows(BusinessException.class, () -> service.draft(id, first));
        assertTrue(last().retryable());
        var retry = api.retry(id, first, new Version(1)).getData();
        assertEquals(retry, api.retry(id, first, new Version(1)).getData());
        assertEquals(2, last().attemptNo());
        assertEquals("RETRY", last().triggerType());
        assertEquals(2, job().occupied());
        decisions(0, "MONITOR");
        worker.poll();
        assertEquals("SUCCEEDED", last().state());
        assertEquals(2, api.history(id, 1, 20).getData().getTotal());
        assertFalse(last().retryable());
        var original = api.history(id, 2, 1).getData().getList().getFirst();
        assertEquals(first, original.id());
        assertFalse(original.retryable(), "后继记录即使在其他页也要关闭重试入口");
        assertThrows(BusinessException.class, () -> queue.manual(id, 1, retry));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run", Integer.class));
    }

    @Test
    void pausedAndCancelledSlotsCannotPublishEvenIfAnAnswerArrives() {
        long pending = queue.manual(id, 1, null);
        assertEquals(1, job().occupied());
        assertThrows(BusinessException.class, () -> service.save(id, settings(1, 1)));
        api.cancel(id, pending);
        worker.poll();
        assertEquals("CANCELLED", last().state());
        assertEquals(0, job().occupied());
        verifyNoInteractions(llm);
        queue.toggle(id, 1, true);
        now = now.plusMinutes(1);
        queue.tick(id, TENANT);
        var claim = queue.claim(executions.selectById(last().id()));
        queue.started(claim, 987L);
        queue.toggle(id, 2, false);
        queue.complete(claim, "迟到的内容", "完成", false);
        assertEquals("CANCELLED", last().state());
        assertNull(executions.selectById(last().id()).getDraft());
        assertEquals(1, job().occupied());
        assertNull(job().nextFireTime());
        now = now.plusHours(3);
        worker.poll();
        assertEquals(2, api.history(id, 1, 20).getData().getTotal());
    }

    @Test
    void schedulingStopsWhenIdentityIsLost() {
        queue.toggle(id, 1, true);
        now = now.plusMinutes(1);
        when(users.getById(REQUESTER)).thenReturn(null);
        worker.poll();
        assertEquals("PAUSED", job().state());
        assertEquals("FAILED", last().state());
        assertEquals("RELEASED", last().budgetState());
        assertEquals(0, job().occupied());
        assertThrows(BusinessException.class, () -> queue.manual(id, job().revision(), last().id()));
        verifyNoInteractions(llm);
    }

    @Test
    void withdrawalBetweenSubmissionAndClaimStopsTheAgentBeforeCallingTheModel() {
        queue.manual(id, 1, null);
        jdbc.update("INSERT INTO ai_agent_access(tenant_id, agent_id, user_id, grants_json, revision, deleted) "
                + "SELECT 7,id,0,'[]',1,0 FROM ai_agent_config WHERE agent_code=?", CODE);
        worker.poll();
        assertEquals("FAILED", last().state());
        assertEquals(0, job().occupied());
        assertNull(last().runId());
        assertThrows(BusinessException.class, () -> queue.toggle(id, 1, true));
        verifyNoInteractions(llm);
    }

    @Test
    void scopeAndPermissionChecksAlsoApplyToHistoryAndStaleRequests() {
        login(REQUESTER, TENANT, "ai:bot:query");
        assertThrows(AccessDeniedException.class, () -> api.trial(id, new Version(1)));
        assertThrows(AccessDeniedException.class, () -> api.toggle(id, new Switch(1, true)));
        assertThrows(AccessDeniedException.class, () -> api.update(id, settings(1, 1)));
        login(REQUESTER, 8, PERMISSIONS.toArray(String[]::new));
        assertEquals(0, api.list("", "", 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> queue.manual(id, 1, null));
        login(72, TENANT, PERMISSIONS.toArray(String[]::new));
        assertThrows(BusinessException.class, () -> api.history(id, 1, 20));
        assertThrows(BusinessException.class, () -> api.update(id, settings(1, 1)));
        login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new));
        api.update(id, settings(1, 1));
        assertThrows(BusinessException.class, () -> api.update(id, settings(1, 2)));
        assertThrows(BusinessException.class, () -> api.toggle(id, new Switch(1, true)));
        assertThrows(BusinessException.class, () -> api.create(new Settings("坏配置", CODE, "10:00", 1,
                "10:00", "10:00", 1, 0)));
        assertThrows(BusinessException.class, () -> api.create(new Settings("换入口", "conversational-assistant",
                "10:00", 1, null, null, 1, 0)));
    }

    @Test
    void concurrentSchedulersClaimOneWindowAndExpiredWorkIsNeverAutomaticallyReplayed() throws Exception {
        api.toggle(id, new Switch(1, true));
        now = now.plusMinutes(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var poll = pool.submit(() -> { start.await(); inTenant(() -> queue.tick(id, TENANT)); return true; });
            var duplicate = pool.submit(() -> { start.await(); inTenant(() -> queue.tick(id, TENANT)); return true; });
            start.countDown();
            assertTrue(poll.get(10, TimeUnit.SECONDS));
            assertTrue(duplicate.get(10, TimeUnit.SECONDS));
            assertEquals(1, api.history(id, 1, 20).getData().getTotal());
            var route = executions.pending(now).getFirst();
            var one = pool.submit(() -> AgentApprovalQueue.withTenant(TENANT, () -> queue.claim(route)));
            var two = pool.submit(() -> AgentApprovalQueue.withTenant(TENANT, () -> queue.claim(route)));
            assertTrue((one.get(10, TimeUnit.SECONDS) == null) != (two.get(10, TimeUnit.SECONDS) == null));
        }
        now = now.plusMinutes(3);
        worker.poll();
        worker.poll();
        assertEquals("FAILED", last().state());
        assertEquals("RELEASED", last().budgetState());
        assertEquals(1, api.history(id, 1, 20).getData().getTotal());
        verifyNoInteractions(llm);
    }

    private void inTenant(Runnable action) {
        // 新线程会继承提交者上下文，显式模拟池中上一个租户，验证执行期间和退出后的两种身份。
        TenantContextHolder.setTenantId(8L);
        try {
            AgentApprovalQueue.withTenant(TENANT, () -> {
                assertEquals(TENANT, TenantContextHolder.getTenantId());
                action.run();
                return null;
            });
            assertEquals(8L, TenantContextHolder.getTenantId());
        } finally {
            TenantContextHolder.clear();
        }
    }

    private AgentGraphRunner graph(AiAgentConfigMapper configs, AiAgentRunStepMapper steps, ToolRegistry tools) {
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
        return new AgentGraphRunner(new AgentGraphRegistry(List.of(graph)), tools, props,
                null, configs, runs, steps, todos, null, models, null, null, json, null, new AiModelResolver(models, module),
                new AgentRunLifecycle(runs, todos, tx),
                skills);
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

}
