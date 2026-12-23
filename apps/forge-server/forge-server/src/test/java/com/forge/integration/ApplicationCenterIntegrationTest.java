package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.permission.DeptDataPermissionRule;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.mybatis.permission.DataPermissionRuleFactoryImpl;
import com.forge.framework.mybatis.permission.DataPermissionRuleHandler;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.application.ApplicationCatalog;
import com.forge.modules.ai.agent.application.ApplicationService;
import com.forge.modules.ai.agent.assistant.AssistantService;
import com.forge.modules.ai.agent.bot.BotTemplateRegistry;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.controller.admin.AiApplicationController;
import com.forge.modules.ai.controller.admin.AiAssistantController;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Entry;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Favorite;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Visit;
import com.forge.modules.ai.dto.agent.AssistantDtos.Change;
import com.forge.modules.ai.dto.agent.AssistantDtos.Reset;
import com.forge.modules.ai.dto.agent.AssistantDtos.Target;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiApplicationPreferenceMapper;
import com.forge.modules.ai.mapper.AiAssistantMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.contract.framework.ai.ContractReviewAgent;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogAgent;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogTool;
import com.forge.modules.workflow.framework.ai.WorkflowDiagnosisAgentAdapter;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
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
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** 用实际模块声明、方法权限、租户拦截和事务验证目录。注册业务定义不运行模型或读取业务实例。 */
class ApplicationCenterIntegrationTest {
    private static final String ACCESS = "ai:application:query";
    private static final String[] CHAT = {ACCESS, "ai:chat:list", "ai:chat:query", "ai:chat:create",
            "ai:agent:run", "ai:agent:query", "ai:team:query"};
    private final WfInstanceQueryMapper instances = mock(WfInstanceQueryMapper.class);
    private boolean businessEnabled = true;
    private JdbcTemplate db;
    private AiApplicationController api;
    private AiAssistantController assistant;

    @BeforeEach
    void setup() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-application-h2.sql"), new ClassPathResource("ai-assistant-h2.sql")).execute(source);
        db = new JdbcTemplate(source);
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_model_config"));
        // 使用应用的完整拦截器链。只装租户插件会漏掉首次写入时 SQL 与映射命令类型不一致的问题。
        var rules = new DataPermissionRuleFactoryImpl(List.of(new DeptDataPermissionRule(tenants)));
        var mybatis = new MybatisPlusConfig(new DataPermissionRuleHandler(rules));
        var plugin = mybatis.mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentAccessMapper.xml"),
                new ClassPathResource("mapper/ai/AiAssistantMapper.xml"));
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(mybatis.metaObjectHandler()));
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiModelConfigMapper.class, AiApplicationPreferenceMapper.class, AiAgentConfigMapper.class,
                AiAgentTeamMapper.class, AiAgentTeamMemberMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var configs = session.getMapper(AiAgentConfigMapper.class);
        var members = session.getMapper(AiAgentTeamMemberMapper.class);
        var agents = new AgentCatalog(List.of(new WorkflowBacklogAgent(new WorkflowBacklogTool(instances)),
                new WorkflowDiagnosisAgentAdapter(null), new ContractReviewAgent(new ObjectMapper()),
                new ContractTemplateDraftAgent(), new GitHubProjectAgent()), configs, new ObjectMapper());
        var policy = new AgentAccessPolicy(session.getMapper(AiAgentAccessMapper.class), null, members, tenants, null);
        var bots = new BotAccess(tenants, null, null, configs, new BotTemplateRegistry(agents, policy, null), null);
        var catalog = new ApplicationCatalog(tenants, configs, session.getMapper(AiAgentTeamMapper.class), members,
                agents, bots, () -> businessEnabled);
        var service = new ProxyFactory(new ApplicationService(catalog, session.getMapper(AiApplicationPreferenceMapper.class)));
        var tx = new TransactionInterceptor();
        tx.setTransactionManager(new DataSourceTransactionManager(source));
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        service.addAdvice(tx);
        var controller = new ProxyFactory(new AiApplicationController((ApplicationService) service.getProxy()));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiApplicationController) controller.getProxy();
        var personal = new ProxyFactory(new AssistantService(tenants, session.getMapper(AiAssistantMapper.class),
                catalog, session.getMapper(AiModelConfigMapper.class), null, null));
        personal.addAdvice(tx);
        var endpoint = new ProxyFactory(new AiAssistantController((AssistantService) personal.getProxy()));
        endpoint.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        assistant = (AiAssistantController) endpoint.getProxy();
        login(7, 71, CHAT);
    }

    private void login(long tenant, long user, String... codes) {
        TenantContextHolder.setTenantId(tenant);
        var identity = new UserContext();
        identity.setTenantId(tenant);
        identity.setUserId(user);
        identity.setAccountType(0);
        UserContext.set(identity);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("test", null, codes));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        UserContext.clear();
        SecurityContextHolder.clearContext();
    }

    private List<String> keys() {
        return api.list().getData().entries().stream().map(Entry::key).toList();
    }

    @Test
    void personalTargetIsScopedAndNeverSilentlyFallsBackWhenRevoked() {
        db.execute("""
                CREATE TABLE ai_model_config(id bigint PRIMARY KEY, model_type varchar(20), model_name varchar(40),
                    status int, is_default int, deleted int DEFAULT 0)
                """);
        db.update("INSERT INTO ai_model_config VALUES (1,'text','可用',1,1,0),(2,'text','停用',0,0,0),"
                + "(3,'image','绘图',1,0,0),(4,'text','已删除',1,0,1)");
        assertThrows(AccessDeniedException.class, () -> assistant.setting());
        String[] rights = {"ai:assistant:query", "ai:chat:list", "ai:chat:query", "ai:chat:create",
                "ai:model:query", "ai:agent:run", "ai:agent:query", "ai:team:query"};
        login(7, 71, rights);
        assertEquals(List.of("model:1", "agent:1", "team:1"),
                assistant.setting().getData().targets().stream().map(Target::key).toList());
        assertThrows(BusinessException.class, () -> assistant.change(new Change("team:2", 0)));
        assistant.change(new Change("team:1", 0));
        assertThrows(BusinessException.class, () -> assistant.change(new Change("model:1", 0)));
        login(7, 72, rights);
        assertEquals(0, assistant.setting().getData().revision());
        login(8, 71, rights);
        assertEquals(0, assistant.setting().getData().revision());
        login(7, 71, "ai:assistant:query");
        var denied = assistant.setting().getData();
        assertTrue(denied.unavailable() && denied.targetKey() == null && denied.targets().isEmpty());
        login(7, 71, rights);
        assertEquals("team:1", assistant.setting().getData().targetKey());
        db.update("UPDATE ai_agent_config SET status=0 WHERE id=1");
        assertTrue(assistant.setting().getData().unavailable());
        assistant.change(new Change("model:1", 1));
        assertEquals("model:1", assistant.setting().getData().targetKey());
        assistant.reset(new Reset(2, null));
        var reset = assistant.setting().getData();
        assertTrue(reset.targetKey() == null && !reset.unavailable());
        assertEquals(1, reset.methodEpoch());
    }

    @Test
    void separatesSameNameAndIdExcludesBrokenMembersAndProjectsOnlyNavigationFields() {
        assertEquals(List.of("agent:1", "team:1"), keys());
        var json = new ObjectMapper().writeValueAsString(api.list().getData());
        assertFalse(json.contains("提示词") || json.contains("主管内部") || json.contains("modelBindings"));
        login(7, 71, ACCESS, "ai:agent:query", "ai:agent:run");
        assertTrue(keys().isEmpty());
        login(7, 71, CHAT);
        db.update("UPDATE ai_agent_config SET status=0 WHERE id=1");
        assertTrue(keys().isEmpty());
        assertThrows(BusinessException.class, () -> api.visit(new Visit("agent:1")));
    }

    @Test
    void tenantUserAndRevocationFilterAllThreeListsEvenForAdministrators() {
        api.favorite(new Favorite("team:1", true));
        api.favorite(new Favorite("agent:1", true));
        api.favorite(new Favorite("team:1", true));
        assertTrue(api.list().getData().recent().isEmpty());
        api.visit(new Visit("agent:1"));
        api.visit(new Visit("team:1"));
        api.visit(new Visit("agent:1"));
        assertEquals(List.of("team:1", "agent:1"), api.list().getData().favorites());
        assertEquals(List.of("agent:1", "team:1"), api.list().getData().recent());
        login(7, 72, CHAT);
        UserContext.get().setAccountType(1);
        assertTrue(api.list().getData().favorites().isEmpty());
        assertTrue(api.list().getData().recent().isEmpty());
        login(8, 71, CHAT);
        assertEquals(List.of("agent:1", "team:2"), keys());
        assertTrue(api.list().getData().favorites().isEmpty());
        assertThrows(BusinessException.class, () -> api.favorite(new Favorite("team:1", true)));
        login(7, 71, ACCESS);
        assertTrue(api.list().getData().favorites().isEmpty());
        assertTrue(api.list().getData().recent().isEmpty());
        assertThrows(BusinessException.class, () -> api.favorite(new Favorite("agent:1", true)));
        assertThrows(BusinessException.class, () -> api.visit(new Visit("https://example.org")));
        login(7, 71, CHAT);
        api.favorite(new Favorite("agent:1", false));
        assertEquals(List.of("team:1"), api.list().getData().favorites());
        assertEquals(List.of("agent:1", "team:1"), api.list().getData().recent());
    }

    @Test
    void requiresCenterPermissionAndValidTenant() {
        login(7, 71, "ai:agent:run");
        assertThrows(AccessDeniedException.class, () -> api.list());
        assertThrows(AccessDeniedException.class, () -> api.visit(new Visit("agent:1")));
        login(7, 71, CHAT);
        TenantContextHolder.setTenantId(8L);
        assertThrows(BusinessException.class, () -> api.list());
        UserContext.get().setAccountType(2);
        assertEquals(List.of("agent:1", "team:2"), keys());
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> api.list());
    }

    @Test
    void businessEntriesRequirePageOperationAndDiagnosisQualification() {
        login(7, 71, ACCESS, "contract:contract:review", "contract:template:list", "contract:template:version");
        assertTrue(keys().isEmpty());
        login(7, 71, ACCESS, "contract:contract:list", "contract:contract:review", "contract:category:list",
                "contract:template:list", "contract:template:create", "contract:template:version",
                "workflow:instance:list", "workflow:instance:query", "workflow:callback:query");
        assertEquals(List.of("business:contract-template-draft", "business:contract-review"), keys());
        UserContext.get().setAccountType(1);
        assertTrue(keys().contains("business:workflow-callback-diagnosis"));
        businessEnabled = false;
        assertTrue(keys().isEmpty());
        assertThrows(BusinessException.class, () -> api.visit(new Visit("business:contract-review")));
        businessEnabled = true;
        assertTrue(keys().contains("business:contract-review"));
        db.update("UPDATE ai_agent_config SET status=0 WHERE id=7");
        assertFalse(keys().contains("business:workflow-callback-diagnosis"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM ai_agent_run", Integer.class));
    }

    @Test
    void projectTemplateRequiresIdentityAdministrationAndDoesNotReadRepository() {
        db.update("INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key,execution_mode,status) "
                + "VALUES(90,'github-project-inspection','项目巡检','conversational-assistant','BUSINESS',1)");
        login(7, 71, ACCESS, "ai:bot:query", "ai:bot:edit", "ai:mcp:query", "ai:mcp:manage");
        assertFalse(keys().contains("template:github-project-inspection"));
        login(7, 71, ACCESS, "ai:bot:query", "ai:bot:edit", "ai:mcp:query", "ai:mcp:manage", "ai:bot:identity");
        assertTrue(keys().contains("template:github-project-inspection"));
        api.visit(new Visit("template:github-project-inspection"));
        verifyNoInteractions(instances);
    }

    @Test
    void templateRequiresToolAndCreateRightsWhilePersonalHistoryRemainsAccessible() {
        login(7, 71, ACCESS, "ai:bot:query", "ai:bot:edit");
        assertEquals(List.of("bot:mine"), keys());
        login(7, 71, ACCESS, "ai:bot:query", "ai:bot:edit", "workflow:instance:list");
        assertEquals(List.of("bot:mine", "template:workflow-backlog-inspection"), keys());
        api.visit(new Visit("template:workflow-backlog-inspection"));
        db.update("INSERT INTO ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) VALUES(7,8,0,'[]',1)");
        assertEquals(List.of("bot:mine"), keys());
        assertTrue(api.list().getData().recent().isEmpty());
        verifyNoInteractions(instances);
    }

    @Test
    void firstFavoriteAndVisitDoNotOverwriteEachOther() throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = List.of(true, false).stream().map(favorite -> pool.submit(() -> {
                try {
                    login(7, 71, CHAT);
                    start.await(5, TimeUnit.SECONDS);
                    if (favorite) api.favorite(new Favorite("agent:1", true));
                    else api.visit(new Visit("agent:1"));
                } finally {
                    clear();
                }
                return true;
            })).toList();
            start.countDown();
            for (var future : futures) assertTrue(future.get(10, TimeUnit.SECONDS));
        }
        assertEquals(List.of("agent:1"), api.list().getData().favorites());
        assertEquals(List.of("agent:1"), api.list().getData().recent());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM ai_application_preference", Integer.class));
    }
}
