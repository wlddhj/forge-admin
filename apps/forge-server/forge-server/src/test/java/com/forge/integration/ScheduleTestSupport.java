package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.bot.BotTemplateRegistry;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.agent.mcp.BotIdentityService;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.bot.BotQueue;
import com.forge.modules.ai.agent.bot.BotReportDelivery;
import com.forge.modules.ai.agent.bot.BotReportService;
import com.forge.modules.ai.agent.bot.BotSchedule;
import com.forge.modules.ai.agent.bot.BotService;
import com.forge.modules.ai.agent.bot.BotWorker;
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
import com.forge.modules.ai.agent.kernel.AgentRunLifecycle;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.agent.kernel.AgentRuntimeImpl;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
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
import com.forge.modules.ai.controller.admin.AiBotReportController;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.ai.mapper.AiBotReportMapper;
import com.forge.modules.ai.mapper.AiBotReportRuleMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogAgent;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogTool;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/** 两类调度共用真实租户拦截、事务、图执行器与 H2。外部模型和身份服务使用测试替身。 */
abstract class ScheduleTestSupport {
    static final long TENANT = 7L;
    static final long REQUESTER = 71L;
    static final String CODE = "workflow-backlog-inspection";
    static final List<String> PERMISSIONS = List.of("ai:bot:query", "ai:bot:edit", "ai:bot:run",
            "ai:bot:toggle", "ai:bot:report", "ai:agent:run", "workflow:instance:list", "ai:agent:query", "ai:agent:job:run");
    final TenantProperties tenants = new TenantProperties();
    final SysUserService users = mock(SysUserService.class);
    final UserAuthCacheService auth = mock(UserAuthCacheService.class);
    final LlmClient llm = mock(LlmClient.class);
    final NativeToolCalling nativeTools = mock(NativeToolCalling.class);
    final JsonMapper json = JsonMapper.builder().build();
    final BotSchedule clock = spy(new BotSchedule());
    LocalDateTime now = LocalDateTime.of(2026, 12, 16, 8, 59);
    JdbcTemplate jdbc;
    TransactionTemplate tx;
    AgentSkillCatalog skills;
    AiAgentRunMapper runs;
    AiAgentTodoMapper todos;
    BotQueue queue;
    BotAccess access;
    BotService service;
    ScheduleDispatcher worker;
    AiBotController api;
    AiBotExecutionMapper executions;
    long id;
    SqlSessionTemplate session;
    AgentGraphRunner runner;
    final BotIdentityService serviceIdentities = mock(BotIdentityService.class);
    final BotMcpGateway github = mock(BotMcpGateway.class);
    BotWorker botSource;
    BotReportService reports;
    BotReportDelivery delivery;
    AiBotReportController reportApi;
    AgentOperationWorker reportCommands;
    AiAgentRunServiceImpl reportTodos;

    @BeforeEach
    void setupSchedule() throws Exception {
        login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new));
        doAnswer(ignored -> now).when(clock).now();
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("schedule-h2.sql"), new ClassPathResource("bot-pilot-h2.sql"),
                new ClassPathResource("bot-reports-h2.sql")).execute(ds);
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
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentAccessMapper.xml"),
                new ClassPathResource("mapper/ai/AiBotMapper.xml"),
                new ClassPathResource("mapper/ai/AutomationCenterMapper.xml"),
                new ClassPathResource("mapper/ai/AiBotExecutionMapper.xml"),
                new ClassPathResource("mapper/ai/AiBotReportMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentOperationMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentJobExecutionMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentApprovalResumeMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentCheckpointMapper.xml"),
                new ClassPathResource("mapper/workflow/WfInstanceQueryMapper.xml"));
        session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> mapper : List.of(AiBotReportRuleMapper.class, AiAgentJobMapper.class, AiAgentConfigMapper.class, AiAgentRunMapper.class, AiAgentTodoMapper.class,
                AiAgentRunStepMapper.class, AiSkillVersionMapper.class, AiSkillGrantMapper.class,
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
        var definitions = new ArrayList<AgentDefinition<?, ?>>(List.of(new WorkflowBacklogAgent(backlog), new GitHubProjectAgent()));
        definitions.addAll(extraTemplates(backlog));
        var catalog = new AgentCatalog(definitions, configs, json);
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
        assertEquals("bot_workflow_backlog", directory.candidates(configs.selectList(null).stream().filter(c -> CODE.equals(c.getAgentCode())).findFirst().orElseThrow()).getFirst().code());
        var registry = new BotTemplateRegistry(catalog, policy, serviceIdentities);
        access = new BotAccess(tenants, mock(TenantApi.class), bots, configs, registry, callers);
        runner = graph(configs, session.getMapper(AiAgentRunStepMapper.class), tools);
        var runtime = new AgentRuntimeImpl(configs, runner,
                tenants, json, catalog, null,
                org.mockito.Mockito.mock(EvaluationOverlay.class));
        var events = session.getMapper(AiBotReportMapper.class);
        var operations = session.getMapper(AiAgentOperationMapper.class);
        delivery = transactional(new BotReportDelivery(access, new AgentTaskActor(users, auth, tenants),
                users, mock(TenantApi.class), tenants, events, operations, executions, clock));
        var commands = transactional(new AgentOperationService(operations, runs, todos, skills, json, List.of(delivery)));
        reports = transactional(new BotReportService(access, delivery, clock, bots, executions,
                session.getMapper(AiBotReportRuleMapper.class), events, runs, commands));
        reportCommands = new AgentOperationWorker(operations, commands, catalog, tx);
        reportTodos = transactional(new AiAgentRunServiceImpl(runs, session.getMapper(AiAgentRunStepMapper.class),
                todos, null, null, null, commands, tenants, null));
        var reporting = new ProxyFactory(new AiBotReportController(reports, delivery));
        reporting.setProxyTargetClass(true);
        reporting.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        reportApi = (AiBotReportController) reporting.getProxy();
        queue = transactional(new BotQueue(access, clock, bots, executions, reports, mock(CostAdmission.class)));
        service = transactional(new BotService(access, clock, queue, bots, executions));
        botSource = new BotWorker(bots, executions, clock, queue, access, runtime, github);
        worker = new ScheduleDispatcher(List.of(botSource), Runnable::run);
        var secured = new ProxyFactory(new AiBotController(service, queue, access));
        secured.setProxyTargetClass(true);
        secured.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiBotController) secured.getProxy();
        id = api.create(settings(0, 2)).getData();
    }

    /** 测试可追加普通业务定义，注册、分发和审批均沿用生产路径。 */
    List<AgentDefinition<?, ?>> extraTemplates(WorkflowBacklogTool backlog) { return List.of(); }

    Settings settings(int revision, int limit) {
        return new Settings("流程巡检", CODE, "09:00", 1, "22:00", "08:00", limit, revision, null, null);
    }

    AgentGraphRunner graph(AiAgentConfigMapper configs, AiAgentRunStepMapper steps, ToolRegistry tools) {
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
                null, configs, runs, steps, todos, session.getMapper(AiAgentCheckpointMapper.class), models, null, null, json, null, new AiModelResolver(models, module),
                new AgentRunLifecycle(runs, todos, tx),
                skills, mock(MemoryRecall.class));
    }

    <T> T transactional(T target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(tx.getTransactionManager());
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(interceptor);
        @SuppressWarnings("unchecked") T managed = (T) proxy.getProxy();
        return managed;
    }

    static SysUser user(long id) {
        var user = new SysUser();
        user.setId(id);
        user.setStatus(1);
        user.setTenantId(TENANT);
        return user;
    }

    void login(long id, long tenant, String... permissions) {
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

    void decisions(long peak, String next) {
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

    ChatResponse response(Map<String, Object> decision) {
        return response(json.writeValueAsString(decision));
    }

    ChatResponse response(String content) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(content);
        return response;
    }

}
