package com.forge.modules.ai.agent.mcp;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.permission.DeptDataPermissionRule;
import com.forge.common.utils.CryptoUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.mybatis.permission.DataPermissionRuleFactoryImpl;
import com.forge.framework.mybatis.permission.DataPermissionRuleHandler;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.ai.controller.admin.AiBotIdentityController;
import com.forge.modules.ai.controller.admin.AiMcpCallController;
import com.forge.modules.ai.controller.admin.AiMcpController;
import com.forge.modules.ai.controller.admin.AiMcpServiceController;
import com.forge.modules.ai.dto.agent.BotIdentityDtos;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Binding;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.agent.McpCallDtos.Query;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Grant;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Item;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Save;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Trial;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiBotIdentityMapper;
import com.forge.modules.ai.mapper.AiMcpMapper;
import com.forge.modules.ai.mapper.AiMcpServiceMapper;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.system.api.tenant.TenantApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 使用生产租户、数据权限、事务、工具策略与方法权限，外部边界用模拟端替代。 */
class McpIntegrationTest {
    private static final String REQUEST = "{\"instanceId\":\"41\",\"recordId\":\"51\"}";
    private static final Server LOCAL = new Server(7L, "ERP", "回执", 11L, "https://local.example/mcp");
    private static final Server OTHER = new Server(8L, "ERP", "另一个租户", 19L, "https://other.example/mcp");
    private static final String DIGEST = "a".repeat(64);
    private static final String[] ALL = {"ai:mcp:query", "ai:mcp:manage", "ai:mcp:use", "ai:mcp:register", "ai:mcp:report",
            "ai:mcp:debug", "ai:mcp:invoke", "ai:agent:run", "workflow:instance:query", "workflow:callback:query"};
    private final McpProperties properties = spy(new McpProperties());
    private final McpClient remote = mock(McpClient.class);
    private final McpReceiptSource proof = mock(McpReceiptSource.class);
    private BotIdentityService identities;
    private BotMcpGateway gateway;
    private AiBotIdentityController bots;
    private final ScheduleClock botClock = mock(ScheduleClock.class);
    private AiMcpCallController history;
    private AiMcpController api;
    private AiMcpServiceController admin;
    private ToolRegistry registry;
    private AgentCatalog catalog;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;

    @BeforeEach
    void prepare() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-mcp-h2.sql"), new ClassPathResource("bot-pilot-h2.sql")).execute(data);
        jdbc = new JdbcTemplate(data);
        var tenants = new TenantProperties();
        tenants.setIgnoreTables(Set.of("ai_agent_config"));
        var rules = new DataPermissionRuleFactoryImpl(List.of(new DeptDataPermissionRule(tenants)));
        var mybatis = new MybatisPlusConfig(new DataPermissionRuleHandler(rules));
        var plugin = mybatis.mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(mybatis.metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentAccessMapper.xml"),
                new ClassPathResource("mapper/ai/AiMcpMapper.xml"),
                new ClassPathResource("mapper/ai/AiBotIdentityMapper.xml"),
                new ClassPathResource("mapper/ai/AiMcpServiceMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiAgentConfigMapper.class);
        var configs = session.getMapper(AiAgentConfigMapper.class);
        var policy = new AgentAccessPolicy(session.getMapper(AiAgentAccessMapper.class), null, null, tenants, null);
        // 仅替代后台用户加载，权限判断仍使用随登录切换的真实 Spring Security 上下文。
        var identity = mock(AssistantToolAccess.class);
        when(identity.asCaller(any(), any())).thenAnswer(inv -> inv.<Supplier<?>>getArgument(1).get());
        registry = new ToolRegistry(List.of(), null, identity, policy);
        var definition = mock(AgentDefinition.class);
        when(definition.spec()).thenReturn(new AgentDefinition.Spec(McpReceiptSource.AGENT_CODE, "诊断",
                McpReceiptSource.SOURCE, "workflow-instance", "排查", List.of(McpReceiptSource.TOOL), 2, 1, 35));
        var json = JsonMapper.builder().build();
        catalog = new AgentCatalog(List.of(definition), configs, json);
        login(7, ALL);
        catalog.run(null);
        var beans = new StaticListableBeanFactory();
        beans.addBean("source", proof);
        properties.setServers(List.of(LOCAL, OTHER));
        properties.setEnabled(true);
        doReturn("tenant-7").when(properties).token(LOCAL);
        doReturn(null).when(properties).token(OTHER);
        when(proof.authorize(7, 11, 41, 51)).thenReturn(DIGEST);
        when(remote.lookup(eq(LOCAL), eq("tenant-7"), eq(DIGEST), any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            inv.getArgument(3, Runnable.class).run();
            return new Receipt(true, "已处理");
        });
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var directory = transactional(new McpDirectory(tenants, properties, session.getMapper(AiMcpServiceMapper.class),
                new CryptoUtils("test-mcp-local-only")));
        var service = transactional(new McpService(tenants, properties, session.getMapper(AiMcpMapper.class), configs,
                catalog, registry, beans.getBeanProvider(McpReceiptSource.class), remote, json, directory));
        beans.addBean("mcpService", service);
        registry.setMcpProvider(new McpAgentTool.Provider(directory, tenants, beans.getBeanProvider(McpService.class)));
        var diagnostics = new ProxyFactory(new AiMcpCallController(new McpCallHistory(tenants,
                session.getMapper(AiMcpMapper.class), session.getMapper(AiMcpServiceMapper.class))));
        diagnostics.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        history = (AiMcpCallController) diagnostics.getProxy();
        var controller = new ProxyFactory(new AiMcpController(service, () -> true));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiMcpController) controller.getProxy();
        var management = new ProxyFactory(new AiMcpServiceController(directory, service));
        management.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        admin = (AiMcpServiceController) management.getProxy();
        identities = transactional(new BotIdentityService(session.getMapper(AiBotIdentityMapper.class),
                session.getMapper(AiMcpMapper.class), session.getMapper(AiMcpServiceMapper.class), directory,
                properties, tenants, mock(TenantApi.class), botClock));
        gateway = transactional(new BotMcpGateway(identities, service));
        var botController = new ProxyFactory(new AiBotIdentityController(identities, gateway));
        botController.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        bots = (AiBotIdentityController) botController.getProxy();
    }

    @SuppressWarnings("unchecked")
    private <T> T transactional(T service) {
        var proxy = new ProxyFactory(service);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        return (T) proxy.getProxy();
    }

    private void login(long tenant, String... permissions) {
        TenantContextHolder.setTenantId(tenant);
        var actor = new UserContext();
        actor.setTenantId(tenant);
        actor.setUserId(71L);
        UserContext.set(actor);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("测试", null, permissions));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    /** 使用真实权限代理、共享数据库和事务，只有外部协议及租户有效期查询使用测试替身。 */
    @Nested
    class BotIdentities {
        private static final String[] MANAGE = {"ai:bot:query", "ai:bot:identity", "ai:mcp:query", "ai:mcp:manage"};
        private static final String[] VERIFY = {"ai:bot:query", "ai:bot:identity", "ai:mcp:query", "ai:mcp:manage",
                "ai:mcp:debug", "ai:bot:run"};
        private final LocalDateTime now = LocalDateTime.of(2026, 12, 20, 23, 55);
        private long serviceId;

        private Binding eligible() {
            serviceId = github();
            when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(321L);
            admin.grant(serviceId, new Grant(3, List.of("list_issues"), "octocat/Hello-World", true));
            login(7, VERIFY);
            var page = bots.list(1, 20).getData();
            assertEquals(1, page.options().size());
            assertFalse(AgentJson.write(page).contains("test-token"));
            return page.options().getFirst().binding();
        }

        private long identity(Binding binding, int limit) {
            bots.create(new BotIdentityDtos.Save(0, "巡检", true, limit, List.of(binding)));
            return Long.parseLong(bots.list(1, 20).getData().list().getFirst().id());
        }

        private AiBotExecution attempt(long identityId, long executionId) {
            var row = new AiBotExecution();
            row.setTenantId(7L);
            row.setOwnerId(71L);
            row.setId(executionId);
            row.setIdentityId(identityId);
            row.setIdentityRevision(1);
            row.setBudgetDay(now.toLocalDate());
            row.setBotId(80L);
            jdbc.update("""
                    INSERT INTO ai_bot_execution(id,tenant_id,bot_id,owner_id,identity_id,identity_revision,
                        window_time,attempt_no,trigger_type,revision,state,budget_day,budget_state,daily_limit,deadline_time)
                    VALUES(?,7,80,71,?,1,?,1,'SCHEDULE',1,'RUNNING',?,'RESERVED',3,?)
                    """, executionId, identityId, now.plusSeconds(executionId), row.getBudgetDay(), now.plusMinutes(2));
            return row;
        }

        @Test
        void expiredOrPreviousDayAttemptCannotConsumeIdentityQuota() {
            long id = identity(eligible(), 2);
            var row = attempt(id, 307);
            when(botClock.now()).thenReturn(now.plusMinutes(2));
            assertEquals(408, assertThrows(BusinessException.class, () -> gateway.patrol(row, () -> {})).getCode());
            // 零点时尚未超过库内截止时刻，仍须拒绝用前一天的尝试扣新一天的额度。
            jdbc.update("UPDATE ai_bot_execution SET deadline_time=? WHERE id=307", now.plusMinutes(6));
            when(botClock.now()).thenReturn(now.plusMinutes(5));
            assertEquals(408, assertThrows(BusinessException.class, () -> gateway.patrol(row, () -> {})).getCode());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_mcp_call WHERE bot_execution_id=307", Integer.class));
            verify(remote, times(0)).invoke(any(), any(), any(), any(), any());
        }

        @Test
        void repositoryChangedAfterProjectQueryRejectsTheEntireSnapshot() {
            long id = identity(eligible(), 2);
            when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(321L, 432L);
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                return "[]";
            });
            var row = attempt(id, 306);
            assertEquals(403, assertThrows(BusinessException.class, () -> gateway.patrol(row, () -> {})).getCode());
            assertEquals("DENIED", jdbc.queryForObject("SELECT result_code FROM ai_mcp_call WHERE bot_execution_id=306", String.class));
            assertEquals(1, bots.list(1, 20).getData().list().getFirst().used());
        }

        @Test
        void projectChargesOncePerAttemptAndRejectsReplayAndInvalidResults() {
            var binding = eligible();
            long id = identity(binding, 3);
            var first = attempt(id, 301);
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                assertNull(UserContext.get());
                assertNull(SecurityContextHolder.getContext().getAuthentication());
                inv.getArgument(4, Runnable.class).run();
                assertEquals(Map.of("owner", "octocat", "repo", "Hello-World", "perPage", 1), inv.getArgument(3));
                return """
                        {"issues":[{"number":110,"title":"项目样本","body":"不可传递的正文"}]}
                        """;
            }).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                return "invalid";
            });
            var evidence = gateway.patrol(first, () -> assertNull(UserContext.get()));
            assertEquals("#110", evidence.items().getFirst().reference());
            assertFalse(evidence.toString().contains("正文"));
            assertEquals(409, assertThrows(BusinessException.class, () -> gateway.patrol(first, () -> {})).getCode());
            assertEquals(502, assertThrows(BusinessException.class, () -> gateway.patrol(attempt(id, 302), () -> {})).getCode());
            assertEquals(2, bots.list(1, 10).getData().list().getFirst().used());
            assertEquals("INVALID", jdbc.queryForObject("SELECT result_code FROM ai_mcp_call WHERE bot_execution_id=302", String.class));
            var call = jdbc.queryForMap("SELECT * FROM ai_mcp_call WHERE bot_execution_id=301");
            assertEquals(0L, call.get("user_id"));
            assertEquals("301", history.detail((Long) call.get("id")).getData().call().botExecutionId());
            var cancelled = attempt(id, 303);
            jdbc.update("UPDATE ai_bot_execution SET state='CANCELLED' WHERE id=303");
            assertThrows(BusinessException.class, () -> gateway.patrol(cancelled, () -> {}));
            assertEquals(2, bots.list(1, 20).getData().list().getFirst().used());
            assertEquals(71L, UserContext.getCurrentUserId());
            login(8, VERIFY);
            assertThrows(BusinessException.class, () -> gateway.patrol(first, () -> {}));
            verify(remote, times(2)).invoke(any(), any(), any(), any(), any());
        }

        private BotIdentityDtos.Trial request(Binding binding) {
            return new BotIdentityDtos.Trial(1, binding, UUID.randomUUID());
        }

        @BeforeEach
        void fixedClock() {
            when(botClock.now()).thenReturn(now);
        }

        @Test
        void managementRequiresSeparatePermissionAndOnlyPublicReadCanBeDelegated() {
            github();
            assertThrows(AccessDeniedException.class, () -> bots.list(1, 20));
            login(7, MANAGE);
            var page = bots.list(1, 20).getData();
            assertTrue(page.options().isEmpty());
            var forged = new Binding(only().tools().getFirst().form().agentCode(), 3);
            assertThrows(BusinessException.class, () -> identity(forged, 1));
            assertThrows(BusinessException.class, () -> bots.create(new BotIdentityDtos.Save(0, "未授权", true, 1, List.of())));
            bots.create(new BotIdentityDtos.Save(0, "待配置", false, 2, List.of()));
            var saved = bots.list(1, 20).getData().list().getFirst();
            assertFalse(saved.enabled());
            assertThrows(AccessDeniedException.class, () -> bots.trial(Long.parseLong(saved.id()), request(forged)));
            login(7, VERIFY);
            assertThrows(BusinessException.class, () -> bots.trial(Long.parseLong(saved.id()), request(forged)));
            assertEquals(0, jdbc.queryForObject("select count(*) from ai_mcp_call where tool_code='MCP_BOT'", Integer.class));
            verify(remote, times(0)).invoke(any(), any(), any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"list_commits", "list_pull_requests"})
        void combinedGrantsRequireSameVerifiedRepositoryAndDistinctTools(String name) {
            var issues = eligible();
            login(7, ALL);
            String path = name.equals("list_commits") ? "repos" : "pull_requests";
            String endpoint = "https://api.githubcopilot.com/mcp/x/" + path + "/readonly";
            admin.create(new Save("SECOND", "第二项", endpoint, null, "test-token-seven", null));
            long secondId = admin.list().getData().services().stream().filter(r -> r.code().equals("SECOND"))
                    .mapToLong(r -> Long.parseLong(r.id())).findFirst().orElseThrow();
            var definition = McpTools.inspect(JsonMapper.builder().build().readTree("""
                    {"name":"%s","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
                    "properties":{"owner":{"type":"string"},"repo":{"type":"string"},"perPage":{"type":"integer"}},
                    "required":["owner","repo"]}}
                    """.formatted(name)), false, McpAdapters.resolve(endpoint));
            when(remote.probe(any(), eq("test-token-seven"))).thenReturn(List.of(definition));
            assertTrue(admin.probe(secondId, 1).getData().success());
            admin.grant(secondId, new Grant(2, List.of(name), "other/repo", true));
            login(7, VERIFY);
            var other = bots.list(1, 20).getData().options().stream().filter(o -> o.toolName().equals(name))
                    .findFirst().orElseThrow().binding();
            for (var wrong : List.of(issues, other)) {
                assertEquals(400, assertThrows(BusinessException.class, () -> bots.create(
                        new BotIdentityDtos.Save(0, "巡检", true, 5, List.of(issues, wrong)))).getCode());
            }
            // 即使同一仓库名称也必须匹配首次核验的数值编号。
            when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(432L, 321L);
            for (int rev = 3; rev <= 4; rev++) {
                admin.grant(secondId, new Grant(rev, List.of(name), "octocat/Hello-World", true));
                var extra = bots.list(1, 20).getData().options().stream().filter(o -> o.toolName().equals(name))
                        .findFirst().orElseThrow().binding();
                var save = new BotIdentityDtos.Save(0, "巡检", true, 5, List.of(issues, extra));
                if (rev == 3) assertEquals(400, assertThrows(BusinessException.class, () -> bots.create(save)).getCode());
                else bots.create(save);
            }
            assertEquals(2, bots.list(1, 20).getData().list().getFirst().bindings().size());
            assertEquals(409, assertThrows(BusinessException.class, () -> identity(issues, 3)).getCode());
            verify(remote, times(0)).invoke(any(), any(), any(), any(), any());
            var saved = bots.list(1, 20).getData().list().getFirst();
            long id = Long.parseLong(saved.id());
            // 同一身份含两项合法授权。只接受其中一项的模板不能少查或多查，也不能占用额度。
            assertEquals(403, assertThrows(BusinessException.class,
                    () -> identities.checkAssignment(id, 1, Set.of("list_issues"))).getCode());
            identities.checkAssignment(id, 1, Set.of("list_issues", name));
            assertEquals(0, bots.list(1, 20).getData().list().getFirst().used());
            var job = attempt(id, 407);
            bots.edit(id, new BotIdentityDtos.Save(1, "巡检", true, 1, saved.bindings()));
            job.setIdentityRevision(2);
            jdbc.update("update ai_bot_execution set identity_revision=2 where id=407");
            assertEquals(429, assertThrows(BusinessException.class, () -> gateway.patrol(job, () -> {})).getCode());
            verify(remote, times(0)).invoke(any(), any(), any(), any(), any());
            jdbc.update("update ai_mcp_setting set call_count=0 where tenant_id=7");
            bots.edit(id, new BotIdentityDtos.Save(2, "巡检", true, 2, saved.bindings()));
            job.setIdentityRevision(3);
            jdbc.update("update ai_bot_execution set identity_revision=3 where id=407");
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                return "[]";
            });
            var evidence = gateway.patrol(job, () -> {});
            assertEquals(List.of("list_issues", name), evidence.items().stream().map(item -> item.tool()).toList());
            assertEquals(2, bots.list(1, 20).getData().list().getFirst().used());
            verify(remote, times(2)).invoke(any(), any(), any(), any(), any());
        }

        @Test
        void serviceRevokedDuringAuthenticatedVerificationStopsBeforeDispatch() {
            eligible();
            when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong())).thenReturn(321L);
            admin.grant(serviceId, new Grant(4, List.of("list_issues"), "octocat/Hello-World", true, true));
            var option = bots.list(1, 20).getData().options().getFirst();
            assertTrue(option.authenticatedVerification());
            long id = identity(option.binding(), 1);
            when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong())).thenAnswer(inv -> {
                try (var pool = Executors.newSingleThreadExecutor()) {
                    pool.submit(() -> {
                        login(7, MANAGE);
                        try { admin.grant(serviceId, new Grant(5, List.of(), null, false)); }
                        finally { clear(); }
                    }).get(5, TimeUnit.SECONDS);
                }
                return 321L;
            });
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                throw new AssertionError("已撤权，禁止发出业务参数");
            });
            assertFalse(bots.trial(id, request(option.binding())).getData().success());
            var latest = bots.list(1, 20).getData().list().getFirst();
            assertEquals(1, latest.used());
            assertEquals(1, latest.invalidCount());
            assertEquals("DENIED", jdbc.queryForObject("select result_code from ai_mcp_call where tool_code='MCP_BOT'", String.class));
        }

        @Test
        void servicePrincipalDoesNotInheritPersonalIdentityOrReturnRemoteData() {
            var binding = eligible();
            long id = identity(binding, 2);
            var input = request(binding);
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                assertNull(UserContext.get());
                assertNull(SecurityContextHolder.getContext().getAuthentication());
                assertEquals(7L, TenantContextHolder.getTenantId());
                assertEquals(Map.of("owner", "octocat", "repo", "Hello-World", "perPage", 1), inv.getArgument(3));
                inv.getArgument(4, Runnable.class).run();
                return "模拟外部正文";
            });
            var result = bots.trial(id, input).getData();
            assertTrue(result.success(), result.message());
            assertFalse(result.message().contains("外部正文"));
            assertEquals(71L, UserContext.getCurrentUserId());
            verify(remote, times(3)).publicRepositoryId(any(), isNull(), anyLong());
            assertEquals(409, assertThrows(BusinessException.class, () -> bots.trial(id, input)).getCode());
            assertEquals(1, bots.list(1, 10).getData().list().getFirst().used());
            var row = jdbc.queryForMap("select * from ai_mcp_call where tool_code='MCP_BOT'");
            assertEquals(0L, row.get("user_id"));
            assertEquals(71L, row.get("create_by"));
            assertFalse(row.toString().contains("外部正文"));
            var detail = history.detail((Long) row.get("id")).getData();
            assertEquals(String.valueOf(id), detail.call().botIdentityId());
            assertEquals(1, detail.call().botRevision());
            assertEquals("SUCCESS", detail.call().resultCode());
            login(8, VERIFY);
            assertTrue(bots.list(1, 20).getData().list().isEmpty());
            assertEquals(404, assertThrows(BusinessException.class, () -> bots.trial(id, input)).getCode());
            assertEquals(404, assertThrows(BusinessException.class, () -> bots.disable(id, new BotIdentityDtos.Disable(1))).getCode());
            assertThrows(BusinessException.class, () -> identity(binding, 1));
            verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
        }

        @Test
        void budgetSurvivesChangesFailuresAndResetsOnlyAtShanghaiMidnight() {
            var binding = eligible();
            long id = identity(binding, 1);
            when(remote.invoke(any(), any(), any(), any(), any())).thenThrow(new McpFailure(McpFailure.Reason.TIMEOUT));
            jdbc.update("update ai_mcp_setting set call_count=6,window_start=CURRENT_TIMESTAMP where tenant_id=7");
            assertEquals(429, assertThrows(BusinessException.class, () -> bots.trial(id, request(binding))).getCode());
            assertEquals(0, bots.list(1, 20).getData().list().getFirst().used());
            jdbc.update("update ai_mcp_setting set call_count=0 where tenant_id=7");
            assertFalse(bots.trial(id, request(binding)).getData().success());
            bots.disable(id, new BotIdentityDtos.Disable(1));
            assertThrows(BusinessException.class, () -> bots.edit(id, new BotIdentityDtos.Save(1, "旧版本", true, 5, List.of(binding))));
            bots.edit(id, new BotIdentityDtos.Save(2, "重新启用", true, 1, List.of(binding)));
            var next = new BotIdentityDtos.Trial(3, binding, UUID.randomUUID());
            assertEquals(429, assertThrows(BusinessException.class, () -> bots.trial(id, next)).getCode());
            when(botClock.now()).thenReturn(now.plusMinutes(5));
            assertEquals(0, bots.list(1, 20).getData().list().getFirst().used());
            assertFalse(bots.trial(id, next).getData().success());
            assertEquals(1, bots.list(1, 20).getData().list().getFirst().used());
            verify(remote, times(2)).invoke(any(), any(), any(), any(), any());
        }

        @Test
        void revokeDuringQueryDiscardsResultAndOldBindingsNeverReactivate() {
            var binding = eligible();
            long id = identity(binding, 3);
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                // 另一个管理请求在发出查询后停用服务身份。
                try (var pool = Executors.newSingleThreadExecutor()) {
                    pool.submit(() -> {
                        login(7, MANAGE);
                        try { bots.disable(id, new BotIdentityDtos.Disable(1)); }
                        finally { clear(); }
                    }).get(5, TimeUnit.SECONDS);
                }
                return "撤权后不可用";
            });
            assertFalse(bots.trial(id, request(binding)).getData().success());
            assertEquals("DENIED", jdbc.queryForObject("select result_code from ai_mcp_call where tool_code='MCP_BOT'", String.class));
            bots.edit(id, new BotIdentityDtos.Save(2, "巡检", true, 3, List.of(binding)));
            assertEquals(409, assertThrows(BusinessException.class, () -> bots.trial(id, request(binding))).getCode());
            admin.grant(serviceId, new Grant(4, List.of(), null, false));
            admin.grant(serviceId, new Grant(5, List.of("list_issues"), "octocat/Hello-World", true));
            assertEquals(1, bots.list(1, 20).getData().list().getFirst().invalidCount());
            assertThrows(BusinessException.class, () -> bots.trial(id, new BotIdentityDtos.Trial(3, binding, UUID.randomUUID())));
            properties.setEnabled(false);
            bots.disable(id, new BotIdentityDtos.Disable(3));
            verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
        }

        @Test
        void twoConcurrentConfirmationsCannotSpendTheLastSlotTwice() throws Exception {
            var binding = eligible();
            long id = identity(binding, 1);
            when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
                inv.getArgument(4, Runnable.class).run();
                return "ok";
            });
            var ready = new CyclicBarrier(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var results = IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
                    login(7, VERIFY);
                    try {
                        ready.await(5, TimeUnit.SECONDS);
                        return bots.trial(id, request(binding)).getData().success() ? 200 : 500;
                    } catch (BusinessException denied) {
                        return denied.getCode();
                    } finally { clear(); }
                })).toList();
                assertEquals(Set.of(200, 429), Set.of(results.get(0).get(8, TimeUnit.SECONDS), results.get(1).get(8, TimeUnit.SECONDS)));
            }
            assertEquals(1, bots.list(1, 20).getData().list().getFirst().used());
            verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
        }
    }

    @Test
    void tenantScopeVersionCredentialAndAuditIsolation() {
        assertFalse(api.setting().getData().active());
        assertFalse(api.receipt(REQUEST).getData().available());
        api.change(new Change("ERP", 0));
        assertThrows(BusinessException.class, () -> api.change(new Change("ERP", 0)));
        assertTrue(api.setting().getData().active());
        tx.executeWithoutResult(status -> assertTrue(api.receipt(REQUEST).getData().available()));
        var profile = api.setting().getData();
        assertEquals("SUCCESS", profile.calls().getFirst().resultCode());
        assertEquals(2, profile.calls().size());
        assertFalse(AgentJson.write(profile.options()).contains("tenant-7"));
        assertFalse(jdbc.queryForList("select * from ai_mcp_call").toString().contains(DIGEST));
        login(8, ALL);
        assertTrue(api.setting().getData().calls().isEmpty());
        assertEquals("19", api.setting().getData().options().getFirst().callbackId());
        assertThrows(BusinessException.class, () -> api.change(new Change("ERP", 0)));
        TenantContextHolder.setTenantId(7L);
        assertThrows(BusinessException.class, () -> api.receipt(REQUEST));
        login(7, ALL);
        doReturn(null).when(properties).token(LOCAL);
        assertFalse(api.receipt(REQUEST).getData().available());
        assertEquals("CREDENTIAL", api.setting().getData().calls().getFirst().resultCode());
        api.change(new Change(null, 1));
        assertThrows(BusinessException.class, () -> api.change(new Change(null, 1)));
        verify(remote).lookup(any(), any(), any(), any());
    }

    /** 真实 MVC 绑定时间和页码。客户端追加租户或用户参数不能改变受控的查询范围。 */
    @Test
    void historyBindsLocalDatesAndNeverAcceptsIdentityFromRequest() throws Exception {
        jdbc.update("INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code,create_time) VALUES"
                + "(7,71,'own','MCP_AGENT','SUCCESS','2026-12-18 23:59:59'),"
                + "(8,72,'other','MCP_TRIAL','SUCCESS','2026-12-18 19:00:00'),"
                + "(7,71,'later','MCP_TRIAL','SUCCESS','2026-12-19 00:00:00')");
        var mvc = MockMvcBuilders.standaloneSetup(history).build();
        var result = mvc.perform(get("/ai/mcp/calls").param("pageNum", "1").param("pageSize", "20")
                .param("startTime", "2026-12-18 00:00:00").param("endTime", "2026-12-18 23:59:59")
                .param("tenantId", "8").param("userId", "72"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var data = new JsonMapper().readTree(result).path("data");
        assertEquals(1, data.path("total").asInt());
        assertEquals("MCP_AGENT", data.path("list").get(0).path("toolCode").stringValue());
        assertFalse(result.contains("requestKey") || result.contains("runId") || result.contains("userId"));
        mvc.perform(get("/ai/mcp/calls").param("pageNum", "0").param("pageSize", "1001"))
                .andExpect(status().isBadRequest());
    }

    /** 条件在数据库中作用于全部历史，未记录阶段的旧调用和失去终态的调用均不得推断发送状态。 */
    @Test
    void traceHistoryFiltersBeyondRecentWithTenantAndLegacyBoundaries() {
        var start = LocalDateTime.of(2026, 12, 18, 8, 0);
        for (int i = 0; i < 26; i++) {
            jdbc.update("INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,service_code,remote_tool,result_code,"
                    + "create_time,deleted) VALUES(?,71,?,'MCP_TRIAL','GH','list_issues',?,?,?)",
                    i == 1 ? 8 : 7, UUID.randomUUID().toString(), i == 3 ? "PENDING" : "SUCCESS",
                    start.plusSeconds(i), i == 2 ? 1 : 0);
        }
        var first = history.page(new Query(1, 20, null, null, null, null, null, null)).getData();
        assertEquals(24L, first.getTotal());
        assertEquals(20, first.getList().size());
        var query = new Query(2, 1, "GH", "list_issues", "SUCCESS", start, start.plusSeconds(4), null);
        var last = history.page(query).getData();
        assertEquals(2L, last.getTotal());
        var row = last.getList().getFirst();
        assertEquals(start, row.createTime());
        var detail = history.detail(Long.parseLong(row.id())).getData();
        assertNull(detail.attempted());
        assertTrue(detail.steps().isEmpty());
        jdbc.update("UPDATE ai_mcp_call SET trace_json=? WHERE id=?", "{invalid-private-data}", row.id());
        var incompatible = history.detail(Long.parseLong(row.id())).getData();
        assertTrue(incompatible.steps().isEmpty());
        assertFalse(AgentJson.write(incompatible).contains("invalid-private-data"));
        var pending = history.page(new Query(1, 5, null, "MCP_TRIAL", "PENDING", null, null, null)).getData();
        var unknown = history.detail(Long.parseLong(pending.getList().getFirst().id())).getData();
        assertNull(unknown.responded());
        assertTrue(unknown.advice().contains("避免重复提交"));
        assertEquals(400, assertThrows(BusinessException.class, () -> history.page(new Query(1, 5, null,
                null, null, start.plusDays(1), start, null))).getCode());
        login(8, ALL);
        assertEquals(404, assertThrows(BusinessException.class, () -> history.detail(Long.parseLong(row.id()))).getCode());
        assertEquals(1L, history.page(query).getData().getTotal());
        login(7, "ai:mcp:invoke");
        assertThrows(AccessDeniedException.class, () -> history.page(query));
        assertThrows(AccessDeniedException.class, () -> history.detail(1));
    }

    /** 核验限流与本地配额分开处理，不保存核验目标或原始响应头。 */
    @Test
    void limitedVerificationUsesLocalAdviceAndNoBusinessDispatch() {
        String snapshot;
        try (var trace = new McpTrace()) {
            McpTrace.verify(false, true);
            trace.limitedUntil(1800000000L);
            snapshot = trace.snapshot(null, trace.elapsed());
        }
        jdbc.update("INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code,trace_json)"
                + " VALUES(7,71,'quota','MCP_AGENT','LIMITED',?)", snapshot);
        var detail = history.detail(1).getData();
        assertTrue(detail.authenticated());
        assertFalse(detail.attempted());
        assertTrue(detail.advice().contains("仓库核验已限流"));
        assertTrue(detail.advice().contains("北京时间"));
    }

    /** 只有当前租户内可读的运行才允许相互定位，删除运行后不删除租户的最小审计。 */
    @Test
    void requiresBothPermissionsAndRunOwnershipToLinkInEitherDirection() {
        jdbc.update("INSERT INTO ai_agent_run(id,user_id,tenant_id) VALUES (91,71,7),(92,72,7),(93,71,8)");
        for (int id : List.of(91,91,92,93)) {
            jdbc.update("INSERT INTO ai_mcp_call(tenant_id,user_id,request_key,tool_code,result_code,run_id)"
                    + " VALUES(7,71,?,'MCP_AGENT','SUCCESS',?)", UUID.randomUUID().toString(), id);
        }
        var query = new Query(1, 20, null, null, null, null, null, 91L);
        assertNull(history.detail(1).getData().runId());
        assertEquals(404, assertThrows(BusinessException.class, () -> history.page(query)).getCode());
        login(7, "ai:mcp:query", "ai:agent:query");
        jdbc.update("UPDATE ai_agent_run SET agent_id=(SELECT MIN(id) FROM ai_agent_config) WHERE id=91");
        assertEquals("91", history.detail(1).getData().runId());
        assertEquals("诊断", history.detail(1).getData().agentName());
        assertEquals(2, history.page(query).getData().getList().size());
        assertNull(history.detail(3).getData().runId());
        assertNull(history.detail(4).getData().runId());
        for (long other : List.of(92L, 93L, 94L)) {
            var hidden = new Query(1, 20, null, null, null, null, null, other);
            assertEquals(404, assertThrows(BusinessException.class, () -> history.page(hidden)).getCode());
        }
        jdbc.update("UPDATE ai_agent_run SET deleted=1 WHERE id=91");
        assertNull(history.detail(1).getData().runId());
        assertEquals(404, assertThrows(BusinessException.class, () -> history.page(query)).getCode());
    }

    @Test
    void fixedWindowPersistsAcrossDisableAndReenable() {
        api.change(new Change("ERP", 0));
        for (int i = 0; i < 6; i++) assertTrue(api.receipt(REQUEST).getData().available());
        api.change(new Change(null, 1));
        api.change(new Change("ERP", 2));
        assertFalse(api.receipt(REQUEST).getData().available());
        assertEquals("LIMITED", api.setting().getData().calls().getFirst().resultCode());
        var limited = history.detail(Long.parseLong(api.setting().getData().calls().getFirst().id())).getData();
        assertEquals(false, limited.attempted());
        assertTrue(limited.advice().contains("共享调用额度"));
        jdbc.update("update ai_mcp_setting set window_start=TIMESTAMPADD(SECOND,-61,CURRENT_TIMESTAMP)");
        assertTrue(api.receipt(REQUEST).getData().available());
        assertEquals(1, jdbc.queryForObject("select call_count from ai_mcp_setting", Integer.class));
        verify(remote, times(7)).lookup(any(), any(), any(), any());
    }

    @Test
    void concurrentRequestsShareOneDatabaseQuota() throws Exception {
        api.change(new Change("ERP", 0));
        try (var pool = Executors.newFixedThreadPool(8)) {
            var calls = IntStream.range(0, 12).mapToObj(i -> pool.submit(() -> {
                login(7, ALL);
                try {
                    return api.receipt(REQUEST).getData().available();
                } finally {
                    clear();
                }
            })).toList();
            int hits = 0;
            for (var call : calls) if (call.get()) hits++;
            assertEquals(6, hits);
        }
        var calls = api.setting().getData().calls();
        assertEquals(12, calls.size());
        assertEquals(6, calls.stream().filter(c -> "LIMITED".equals(c.resultCode())).count());
        verify(remote, times(6)).lookup(any(), any(), any(), any());
    }

    @Test
    void disallowsMixedParametersMissingPermissionsAndUnapprovedService() {
        for (String body : List.of(REQUEST.replace("}", ",\"url\":\"evil\"}"), REQUEST + "{}",
                REQUEST.replace("\"41\"", "41"), REQUEST.replace("51", "0"),
                REQUEST.replace("}", ",\"instanceId\":\"41\"}"), REQUEST.replace("51", "9223372036854775808"))) {
            assertThrows(BusinessException.class, () -> api.receipt(body));
        }
        assertThrows(BusinessException.class, () -> api.change(new Change("OTHER", 0)));
        login(7, "ai:mcp:query");
        assertThrows(AccessDeniedException.class, () -> api.change(new Change("ERP", 0)));
        assertThrows(AccessDeniedException.class, () -> api.receipt(REQUEST));
        login(7, "ai:mcp:use", "workflow:instance:query");
        assertThrows(AccessDeniedException.class, () -> api.receipt(REQUEST));
        verifyNoInteractions(remote);
    }

    @Test
    void revokedGrantChangedEndpointAndDisabledDeploymentBlockExternalTraffic() {
        api.change(new Change("ERP", 0));
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) "
                + "select 7,id,0,'[]',1 from ai_agent_config");
        assertFalse(api.setting().getData().agentAllowed());
        assertFalse(api.receipt(REQUEST).getData().available());
        assertEquals("DENIED", api.setting().getData().calls().getFirst().resultCode());
        jdbc.update("delete from ai_agent_access");
        properties.setServers(List.of(new Server(7L, "ERP", "新地址", 11L, "https://new.example/mcp")));
        assertFalse(api.receipt(REQUEST).getData().available());
        properties.setEnabled(false);
        api.change(new Change(null, 1));
        assertFalse(api.receipt(REQUEST).getData().available());
        verifyNoInteractions(remote);
    }

    @Test
    void neverPublishesAnInFlightResultAfterStop() {
        api.change(new Change("ERP", 0));
        when(remote.lookup(eq(LOCAL), eq("tenant-7"), eq(DIGEST), any())).thenAnswer(inv -> {
            api.change(new Change(null, 1));
            return new Receipt(true, "过期结果");
        });
        var result = api.receipt(REQUEST).getData();
        assertFalse(result.available());
        assertFalse(result.message().contains("过期结果"));
        assertEquals("DISABLED", api.setting().getData().calls().getFirst().resultCode());
    }

    private static final String ADDRESS = "https://orders.example.com/mcp";
    private static final Save ORDER_SERVICE = new Save("ORDERS", "订单", ADDRESS, 11L, "test-token-seven", null);
    private static final Tool ORDERS = new Tool(McpTools.ORDERS, "订单积压", null, "hash1");
    private static final Tool RECEIPT = new Tool(McpTools.RECEIPT, "回执", null, "hash2");
    private static final Tool REJECTED = new Tool("transfer", "其他", "写入", "hash3");

    private Item only() {
        return admin.list().getData().services().getFirst();
    }

    private long github() {
        admin.create(new Save("GITHUB", "GitHub Issues", "https://api.githubcopilot.com/mcp/x/issues/readonly",
                null, "test-token-seven", null));
        long id = Long.parseLong(only().id());
        var definition = McpTools.inspect(JsonMapper.builder().build().readTree("""
                {"name":"list_issues","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
                "properties":{"owner":{"type":"string"},"repo":{"type":"string"},"perPage":{"type":"number"}},
                "required":["owner","repo"]}}
                """), false, McpAdapters.resolve(only().endpoint()));
        when(remote.probe(any(), eq("test-token-seven"))).thenReturn(List.of(definition));
        assertTrue(admin.probe(id, 1).getData().success());
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(2, List.of("list_issues"))));
        assertThrows(BusinessException.class, () -> admin.trial(id, new Trial(2, "list_issues", Map.of())));
        admin.grant(id, new Grant(2, List.of("list_issues"), "octocat/Hello-World"));
        return id;
    }

    /** 真实授权事务和角色校验。未开启、错误服务、失效版本或私有仓库不得打开免审批。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicGrantVerifiesOutsideTransactionAndCannotCrossServiceOrTenant(boolean authenticated) {
        String expectedToken = authenticated ? "test-token-seven" : null;
        long id = github();
        var request = new Grant(3, List.of("list_issues"), "octocat/Hello-World", true, authenticated);
        assertFalse(only().publicRead());
        assertEquals("github", only().adapter());
        login(7, "ai:mcp:query", "ai:mcp:register");
        assertThrows(AccessDeniedException.class, () -> admin.grant(id, request));
        login(8, ALL);
        assertThrows(BusinessException.class, () -> admin.grant(id, request));
        login(7, ALL);
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(2, request.tools(), request.repository(), true, authenticated)));
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(3, List.of(), request.repository(), true, authenticated)));
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(3, request.tools(), "owner/..", true, authenticated)));
        verify(remote, times(0)).publicRepositoryId(any(), any(), anyLong());
        when(remote.publicRepositoryId(any(), eq(expectedToken), anyLong())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            throw new McpFailure(McpFailure.Reason.DENIED);
        }).thenReturn(321L);
        tx.executeWithoutResult(ignored -> assertThrows(BusinessException.class, () -> admin.grant(id, request)));
        assertFalse(only().publicRead());
        assertEquals(3, only().revision());
        tx.executeWithoutResult(ignored -> admin.grant(id, request));
        assertTrue(only().publicRead());
        assertEquals(authenticated, only().authenticatedVerification());
        assertEquals(4, only().revision());
        assertEquals(List.of("ALWAYS", "FIRST", "NONE"), registry.mcpCandidates().getFirst().approvalOptions());
        assertEquals(321L, jdbc.queryForObject("select public_repository_id from ai_mcp_service", Long.class));
        assertTrue(admin.probe(id, 4).getData().success());
        assertTrue(only().publicRead());
        assertEquals(authenticated, only().authenticatedVerification());
    }

    @Test
    void publicVerificationExplainsBlockedDnsAndRateLimitWithoutChangingGrants() {
        long id = github();
        var request = new Grant(3, List.of("list_issues"), "octocat/Hello-World", true);
        when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenThrow(new McpFailure(McpFailure.Reason.ADDRESS))
                .thenThrow(new McpFailure(McpFailure.Reason.LIMITED));
        var blocked = assertThrows(BusinessException.class, () -> admin.grant(id, request));
        assertTrue(blocked.getMessage().contains("api.github.com"));
        assertTrue(blocked.getMessage().contains("Fake-IP"));
        assertFalse(blocked.getMessage().contains("api.githubcopilot.com") || blocked.getMessage().contains("octocat"));
        assertTrue(assertThrows(BusinessException.class, () -> admin.grant(id, request)).getMessage().contains("限流"));
        assertEquals(3, only().revision());
        assertEquals(request.tools(), only().grants());
        assertFalse(only().publicRead());
    }

    /** 切换核验方式需要管理员明确同意，失败不降级、不改版本，取消复用无需联网。 */
    @Test
    void tokenVerificationIsExplicitAndCanBeWithdrawnOfflineWithoutRotatingBindings() {
        long id = github();
        assertEquals("api.github.com", only().verificationHost());
        var code = registry.mcpDefinitions().getFirst().code();
        var tools = List.of("list_issues");
        String repo = "octocat/Hello-World";
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(3, tools, repo, false, true)));
        when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, tools, repo, true));
        assertFalse(only().authenticatedVerification());
        var enable = new Grant(4, tools, repo, true, true);
        when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong()))
                .thenThrow(new McpFailure(McpFailure.Reason.CREDENTIAL)).thenReturn(321L);
        var denied = assertThrows(BusinessException.class, () -> admin.grant(id, enable));
        assertTrue(denied.getMessage().contains("api.github.com") && denied.getMessage().contains("令牌"));
        assertFalse(denied.getMessage().contains("test-token-seven"));
        assertFalse(only().authenticatedVerification());
        assertTrue(only().publicRead());
        assertEquals(4, only().revision());
        admin.grant(id, enable);
        assertTrue(only().authenticatedVerification());
        assertFalse(AgentJson.write(only()).contains("test-token-seven"));
        assertEquals(code, registry.mcpDefinitions().getFirst().code());
        properties.setEnabled(false);
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(5, tools, "org/another", true, false)));
        admin.grant(id, new Grant(5, tools, repo, true, false));
        assertFalse(only().authenticatedVerification());
        assertTrue(only().publicRead());
        assertEquals(code, only().tools().getFirst().form().agentCode());
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(6, tools, repo, true, true)));
        verify(remote, times(1)).publicRepositoryId(any(), isNull(), anyLong());
        verify(remote, times(2)).publicRepositoryId(any(), eq("test-token-seven"), anyLong());
    }

    /** 发现与单独调整超时保留授权，更换令牌、取消资格或失去最后一个工具清空发送许可。 */
    @ParameterizedTest
    @ValueSource(strings = {"rotate", "disable", "revoke", "discovery", "remove"})
    void verificationConsentFollowsServiceAndGrantedTools(String change) {
        long id = github();
        var tools = List.of("list_issues");
        String repo = "octocat/Hello-World";
        when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, tools, repo, true, true));
        assertTrue(admin.probe(id, 4).getData().success());
        String endpoint = only().endpoint();
        admin.edit(id, new Save("GITHUB", "GitHub Issues", endpoint, null, null, 5, 13));
        assertTrue(only().authenticatedVerification());
        switch (change) {
            case "rotate" -> admin.edit(id, new Save("GITHUB", "GitHub Issues", endpoint, null, "changed", 6));
            case "disable" -> admin.grant(id, new Grant(6, tools, repo, false, false));
            case "revoke" -> admin.grant(id, new Grant(6, List.of()));
            case "remove" -> admin.remove(id, 6);
            case "discovery" -> {
                when(remote.probe(any(), any())).thenReturn(List.of(REJECTED));
                assertTrue(admin.probe(id, 6).getData().success());
            }
            default -> throw new AssertionError(change);
        }
        assertEquals(0, jdbc.queryForObject("select is_verification_authenticated from ai_mcp_service where id=?", Integer.class, id));
        assertNull(jdbc.queryForObject("select public_repository_id from ai_mcp_service where id=?", Long.class, id));
        verify(remote, times(1)).publicRepositoryId(any(), any(), anyLong());
    }

    /** 只撤销部分工具无需联网，不能夹带换仓、增加工具或改变保留工具的绑定。 */
    @Test
    void offlinePublicReadReductionOnlyRetainsExistingBindings() {
        long id = github();
        var original = only().tools().getFirst();
        var issues = new Tool(original.name(), original.title(), null, original.fingerprint(),
                new Form(true, original.form().schema(), null, null));
        var commits = new Tool("list_commits", "提交记录", null, "commits", issues.form());
        when(remote.probe(any(), any())).thenReturn(List.of(issues, commits));
        assertTrue(admin.probe(id, 3).getData().success());
        when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(321L);
        String repo = "octocat/Hello-World";
        var both = List.of(issues.name(), commits.name());
        admin.grant(id, new Grant(4, both, repo, true));
        var binding = only().tools().getFirst().form().agentCode();
        properties.setEnabled(false);
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(5, List.of(issues.name()), "a/b", true)));
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(5, List.of(issues.name()), repo, true, true)));
        admin.grant(id, new Grant(5, List.of(issues.name()), repo, true));
        assertTrue(only().publicRead());
        assertEquals(List.of(issues.name()), only().grants());
        assertEquals(binding, only().tools().getFirst().form().agentCode());
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(6, both, repo, true)));
        verify(remote, times(1)).publicRepositoryId(any(), isNull(), anyLong());
    }

    @Test
    void genericMcpCannotUsePublicReadEvenWithARepositoryName() {
        long id = prepareOnline();
        assertThrows(BusinessException.class, () -> admin.grant(id,
                new Grant(2, List.of(ORDERS.name()), "octocat/Hello-World", true)));
        assertThrows(BusinessException.class, () -> admin.grant(id,
                new Grant(2, List.of(ORDERS.name()), "octocat/Hello-World", true, true)));
        assertNull(only().verificationHost());
        verify(remote, times(0)).publicRepositoryId(any(), any(), anyLong());
        assertFalse(only().publicRead());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicVerificationCannotOverwriteConcurrentRevocation(boolean authenticated) {
        String expectedToken = authenticated ? "test-token-seven" : null;
        long id = github();
        when(remote.publicRepositoryId(any(), eq(expectedToken), anyLong())).thenAnswer(inv -> {
            admin.grant(id, new Grant(3, List.of()));
            return 321L;
        });
        var request = new Grant(3, List.of("list_issues"), "octocat/Hello-World", true, authenticated);
        assertEquals(409, assertThrows(BusinessException.class, () -> admin.grant(id, request)).getCode());
        assertTrue(only().grants().isEmpty());
        assertFalse(only().publicRead());
        assertFalse(only().authenticatedVerification());
    }

    /** 验证开启后仍需独立选择，执行前复查公开性，仓库同名重建和在途转私有均不得交出结果。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicReadChecksCurrentIdentityBeforeDispatchAndAfterResponse(boolean authenticated) {
        String expectedToken = authenticated ? "test-token-seven" : null;
        long id = github();
        String code = registry.mcpDefinitions().getFirst().code();
        var caller = ToolExecutionContext.of(71L, 7L);
        when(remote.publicRepositoryId(any(), eq(expectedToken), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, List.of("list_issues"), "octocat/Hello-World", true, authenticated));
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) values(7,61,0,?,1)",
                AgentJson.write(List.of(code)));
        assertTrue(registry.interactiveRun(caller, false).forAgent(61L, null, caller).requiresApproval(List.of(code)));
        jdbc.update("update ai_agent_access set approval_json=?,revision=2 where agent_id=61",
                AgentJson.write(new AgentAccessPolicy.Settings(Map.of(code, "NONE"))));
        var run = registry.interactiveRun(caller, false).forAgent(61L, null, caller, 91L);
        assertFalse(run.requiresApproval(List.of(code)));
        assertThrows(BusinessException.class, () -> run.execute(code, Map.of("owner", "someone"), caller));
        var calls = new AtomicInteger();
        when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            calls.incrementAndGet();
            McpTrace.dispatch(false);
            McpTrace.dispatch(true);
            return "公开仓库结果";
        });
        jdbc.update("INSERT INTO ai_agent_run(id,user_id,tenant_id) VALUES(101,71,7)");
        // 模拟 MCP 客户端仅调用了两次核验，卡片不能捏造未实际进入的协议阶段。
        var phases = new ArrayList<Phase>();
        var out = (AgentToolOutput) run.execute(code, Map.of(), caller, false, 101L, phases::add);
        assertEquals(List.of(Phase.VERIFY, Phase.REVERIFY), phases);
        var auditId = Long.parseLong(api.setting().getData().calls().getFirst().id());
        var trace = history.detail(auditId).getData();
        assertEquals("NONE", trace.approvalMode());
        assertEquals("octocat/Hello-World", trace.repository());
        assertEquals(authenticated, trace.authenticated());
        assertEquals(true, trace.responded());
        assertTrue(trace.steps().stream().anyMatch(s -> s.title().equals("返回后仓库核验")));
        assertEquals(101L, jdbc.queryForObject("SELECT run_id FROM ai_mcp_call WHERE id=?", Long.class, auditId));
        String snapshot = jdbc.queryForObject("SELECT trace_json FROM ai_mcp_call WHERE id=?", String.class, auditId);
        assertFalse(snapshot.contains("octocat") || snapshot.contains("test-token") || snapshot.contains("公开仓库结果"));
        assertTrue(run.mcpEvidence(code, AgentJson.write(out.modelData())).contains("公开仓库结果"));
        verify(remote, times(3)).publicRepositoryId(argThat(target ->
                "https://api.github.com/repos/octocat/Hello-World".equals(target.uri().toString())), eq(expectedToken), anyLong());
        when(remote.publicRepositoryId(any(), eq(expectedToken), anyLong())).thenReturn(999L, 321L)
                .thenThrow(new McpFailure(McpFailure.Reason.DENIED),
                        McpFailure.verificationTimeout(Duration.ofSeconds(5), Duration.ofSeconds(5).toNanos()));
        assertEquals(403, assertThrows(BusinessException.class, () -> run.execute(code, Map.of(), caller)).getCode());
        assertEquals(1, calls.get());
        var revoked = assertThrows(BusinessException.class, () -> run.execute(code, Map.of(), caller));
        assertEquals(403, revoked.getCode());
        assertFalse(revoked.getMessage().contains("公开仓库结果"));
        var denied = history.detail(Long.parseLong(api.setting().getData().calls().getFirst().id())).getData();
        assertTrue(denied.advice().contains("结果已丢弃"));
        assertTrue(denied.attempted());
        assertTrue(revoked.getMessage().contains("api.github.com"));
        assertFalse(revoked.getMessage().contains("octocat"));
        assertEquals("DENIED", api.setting().getData().calls().getFirst().resultCode());
        assertEquals(2, calls.get());
        var timeout = assertThrows(BusinessException.class, () -> run.execute(code, Map.of(), caller));
        assertEquals(504, timeout.getCode());
        assertTrue(timeout.getMessage().contains("api.github.com"));
        var timedOut = api.setting().getData().calls().getFirst();
        assertEquals("TIMEOUT", timedOut.resultCode());
        assertEquals("仓库核验超时（单次核验上限 5 秒）", timedOut.timeoutDetail());
        var detail = history.detail(Long.parseLong(timedOut.id())).getData();
        assertEquals(timedOut.timeoutDetail(), detail.call().timeoutDetail());
        assertTrue(detail.advice().contains("调高整轮时限不会提高单次核验上限"));
        assertFalse(detail.attempted());
        assertFalse(detail.responded());
        assertEquals("调用前仓库核验", detail.steps().getLast().title());
        assertEquals(2, calls.get());
        admin.grant(id, new Grant(4, List.of("list_issues"), "github/github-mcp-server", false, false));
        assertNull(history.detail(auditId).getData().repository());
    }

    /** 复用许可在业务外呼期间被撤销，旧请求不能再使用令牌核验，也不能保留结果。 */
    @Test
    void withdrawingTokenWhileQueryRunsBlocksPostCheckAndDropsResult() {
        long id = github();
        String repo = "octocat/Hello-World";
        var tools = List.of("list_issues");
        var caller = ToolExecutionContext.of(71L, 7L);
        when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, tools, repo, true, true));
        var code = registry.mcpDefinitions().getFirst().code();
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,approval_json,revision) values(7,61,0,?,?,1)",
                AgentJson.write(List.of(code)), AgentJson.write(new AgentAccessPolicy.Settings(Map.of(code, "NONE"))));
        var run = registry.interactiveRun(caller, false).forAgent(61L, null, caller, 91L);
        when(remote.invoke(any(), eq("test-token-seven"), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            admin.grant(id, new Grant(4, tools, repo, true, false));
            return "在途结果";
        });
        var rejected = assertThrows(BusinessException.class, () -> run.execute(code, Map.of(), caller));
        assertEquals(403, rejected.getCode());
        assertFalse(rejected.getMessage().contains("在途结果"));
        assertFalse(only().authenticatedVerification());
        assertTrue(only().publicRead());
        assertEquals("DENIED", api.setting().getData().calls().getFirst().resultCode());
        verify(remote, times(2)).publicRepositoryId(any(), eq("test-token-seven"), anyLong());
        verify(remote, times(0)).publicRepositoryId(any(), isNull(), anyLong());
    }

    /** 人工试查继续携带 MCP 凭据，只在 Agent 免审批分支执行公开性核验。 */
    @Test
    void authorizedTrialDoesNotSpendRepositoryVerificationQuota() {
        long id = github();
        when(remote.publicRepositoryId(any(), eq("test-token-seven"), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, List.of("list_issues"), "octocat/Hello-World", true, true));
        when(remote.invoke(any(), eq("test-token-seven"), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            return "issue";
        });
        assertTrue(admin.trial(id, new Trial(4, "list_issues", Map.of("perPage", 1))).getData().success());
        verify(remote, times(1)).publicRepositoryId(any(), any(), anyLong());
    }

    /** 即使停止外呼也可关闭资格。恢复后原工具编码和已保存的免审批策略全部失效。 */
    @Test
    void revokingAndReenablingPublicReadRequiresFreshAgentBinding() {
        long id = github();
        var caller = ToolExecutionContext.of(71L, 7L);
        when(remote.publicRepositoryId(any(), isNull(), anyLong())).thenReturn(321L);
        admin.grant(id, new Grant(3, List.of("list_issues"), "octocat/Hello-World", true));
        String old = registry.mcpDefinitions().getFirst().code();
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,approval_json,revision) values(7,61,0,?,?,1)",
                AgentJson.write(List.of(old)), AgentJson.write(new AgentAccessPolicy.Settings(Map.of(old, "NONE"))));
        var directory = registry.interactiveRun(caller, false).forAgent(61L, null, caller, 91L);
        assertFalse(directory.requiresApproval(List.of(old)));
        properties.setEnabled(false);
        admin.grant(id, new Grant(4, List.of("list_issues"), "octocat/Hello-World", false));
        assertFalse(only().publicRead());
        verify(remote, times(1)).publicRepositoryId(any(), isNull(), anyLong());
        properties.setEnabled(true);
        admin.grant(id, new Grant(5, List.of("list_issues"), "octocat/Hello-World", true));
        assertFalse(old.equals(registry.mcpDefinitions().getFirst().code()));
        assertThrows(BusinessException.class, () -> directory.execute(old, Map.of(), caller));
        assertTrue(registry.interactiveRun(caller, false).forAgent(61L, null, caller, 91L).availableTools(null).isEmpty());
        verify(remote, times(0)).invoke(any(), any(), any(), any(), any());
    }

    /** 存量 GitHub 服务默认放宽时限。调节和还原都不应丢失仓库或生成新的 Agent 工具编码。 */
    @Test
    void githubTimeoutRetainsGrantsAndReportsOnlyLocalDiagnostics() {
        long id = github();
        var before = only();
        assertNull(before.timeoutSeconds());
        assertEquals(20, before.effectiveTimeoutSeconds());
        var edit = new Save(before.code(), before.name(), before.endpoint(), null, null, before.revision(), 35);
        login(7, "ai:mcp:query", "ai:mcp:manage");
        assertThrows(AccessDeniedException.class, () -> admin.edit(id, edit));
        login(8, ALL);
        assertThrows(BusinessException.class, () -> admin.edit(id, edit));
        login(7, ALL);
        admin.edit(id, edit);
        assertThrows(BusinessException.class, () -> admin.edit(id, edit));
        var after = only();
        assertEquals(35, after.timeoutSeconds());
        assertEquals(35, after.effectiveTimeoutSeconds());
        assertEquals(before.grants(), after.grants());
        assertEquals(before.tools(), after.tools());
        assertEquals(before.checkedAt(), after.checkedAt());
        assertEquals(4, after.revision());
        when(remote.invoke(any(), eq("test-token-seven"), any(), any(), any())).thenAnswer(inv -> {
            var server = inv.<Server>getArgument(0);
            assertEquals(35, server.effectiveTimeoutSeconds());
            throw McpFailure.timeout(McpFailure.Stage.CALL, server.effectiveTimeoutSeconds(), false);
        });
        var result = admin.trial(id, new Trial(4, "list_issues", Map.of())).getData();
        assertFalse(result.success());
        var call = api.setting().getData().calls().getFirst();
        assertEquals("TIMEOUT", call.resultCode());
        assertEquals("工具调用阶段超时（整轮限时 35 秒）", call.timeoutDetail());
        assertTrue(result.message().contains(call.timeoutDetail()));
        assertTrue(result.message().contains("毫秒"));
        assertTrue(call.elapsedMs() >= 0);
        assertFalse(AgentJson.write(call).contains("test-token-seven"));
        assertFalse(AgentJson.write(call).contains("octocat"));
        admin.edit(id, new Save(before.code(), before.name(), before.endpoint(), null, null, 4, null));
        assertEquals(20, only().effectiveTimeoutSeconds());
        assertNull(only().timeoutSeconds());
        assertEquals(before.tools(), only().tools());
        assertEquals(call, api.setting().getData().calls().getFirst());
    }

    @Test
    void trialUsesTheGrantedRepositoryOnlyAndChecksRevocationAfterCall() {
        long id = github();
        var input = new Trial(3, "list_issues", Map.of());
        assertThrows(BusinessException.class, () -> admin.trial(id, new Trial(3, "list_issues", Map.of("repo", "other"))));
        login(7, "ai:mcp:query", "ai:mcp:manage", "ai:mcp:invoke");
        assertThrows(AccessDeniedException.class, () -> admin.trial(id, input));
        login(8, ALL);
        assertThrows(BusinessException.class, () -> admin.trial(id, input));
        assertTrue(registry.mcpDefinitions().isEmpty());
        login(7, "ai:mcp:query", "ai:mcp:debug");
        when(remote.invoke(any(), eq("test-token-seven"), any(), any(), any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertEquals(Map.of("owner", "octocat", "repo", "Hello-World", "perPage", 5), inv.getArgument(3));
            inv.<Runnable>getArgument(4).run();
            return "Issue #42";
        });
        tx.executeWithoutResult(status -> assertEquals("Issue #42", admin.trial(id, input).getData().message()));
        assertEquals("MCP_TRIAL", api.setting().getData().calls().getFirst().toolCode());
        login(7, ALL);
        when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            admin.grant(id, new Grant(3, List.of()));
            return "撤权前的结果";
        });
        var stopped = admin.trial(id, input).getData();
        assertFalse(stopped.success());
        assertFalse(stopped.message().contains("撤权前"));
        assertEquals("DENIED", api.setting().getData().calls().getFirst().resultCode());
    }

    /** 外呼已发出后另一节点撤权，审计与 Agent 工具步骤都要保留拒绝原因，不能交出返回内容。 */
    @Test
    void agentRevokedWhileAwaitingResponsePreservesAccessDenial() {
        long id = github();
        String code = registry.mcpDefinitions().getFirst().code();
        var user = ToolExecutionContext.of(71L, 7L);
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) values(7,61,0,?,1)",
                AgentJson.write(List.of(code)));
        var run = registry.interactiveRun(user, true).forAgent(61L, null, user);
        when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            admin.grant(id, new Grant(3, List.of()));
            return "撤权后到达的外部数据";
        });

        var denied = assertThrows(BusinessException.class, () -> run.execute(code, Map.of(), user, true));
        assertEquals(403, denied.getCode());
        assertFalse(denied.getMessage().contains("外部数据"));
        var call = api.setting().getData().calls().getFirst();
        assertEquals("MCP_AGENT", call.toolCode());
        assertEquals("list_issues", call.remoteTool());
        assertEquals("DENIED", call.resultCode());
        verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
    }

    /** PR 列表、详情、PR 内提交和仓库历史分别授权。复用真实注册表、审批门禁和撤权逻辑，只模拟出站服务。 */
    @ParameterizedTest
    @ValueSource(strings = {"list_pull_requests", "get", "get_commits", "list_commits"})
    void githubPrAndCommitEvidenceIsScopedToTheApprovedQuery(String action) {
        boolean detail = action.startsWith("get");
        boolean commits = action.equals("list_commits");
        String name = detail ? "pull_request_read" : action;
        String endpoint = "https://api.githubcopilot.com/mcp/x/" + (commits ? "repos" : "pull_requests") + "/readonly";
        admin.create(new Save("GITHUB_TEST", "外部自定义名称", endpoint, null, "test-token-seven", null));
        long id = Long.parseLong(only().id());
        String fields = detail ? """
                ,"pullNumber":{"type":"number"},"method":{"type":"string","enum":["get","get_commits"]}
                """ : commits ? ",\"sha\":{\"type\":\"string\"}" : ",\"state\":{\"type\":\"string\"}";
        String schema = """
                {"name":"%s","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
                "properties":{"owner":{"type":"string"},"repo":{"type":"string"},"perPage":{"type":"number"}%s},
                "required":["owner","repo"%s]}}
                """.formatted(name, fields, detail ? ",\"pullNumber\",\"method\"" : "");
        var definition = McpTools.inspect(JsonMapper.builder().build().readTree(schema), false, McpAdapters.resolve(endpoint));
        when(remote.probe(any(), eq("test-token-seven"))).thenReturn(List.of(definition));
        assertTrue(admin.probe(id, 1).getData().success());
        admin.grant(id, new Grant(2, List.of(name), "octocat/Hello-World"));
        String code = registry.mcpDefinitions().getFirst().code();
        var user = ToolExecutionContext.of(71L, 7L);
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) values(7,61,0,?,1)",
                AgentJson.write(List.of(code)));
        var run = registry.interactiveRun(user, false).forAgent(61L, null, user);
        assertTrue(run.requiresApproval(List.of(code)));
        Map<String, Object> args = detail ? Map.of("method", action, "pullNumber", 42)
                : commits ? Map.of("sha", "private-topic") : Map.of("state", "all");
        assertThrows(BusinessException.class, () -> run.execute(code, args, user));
        var spoofed = new HashMap<>(args);
        spoofed.put("repo", "Other");
        assertThrows(BusinessException.class, () -> admin.trial(id, new Trial(3, name, spoofed)));
        assertThrows(BusinessException.class, () -> run.execute(code, spoofed, user, true));
        when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            assertEquals(name, inv.<Tool>getArgument(2).name());
            var sent = new HashMap<>(args);
            sent.putAll(Map.of("owner", "octocat", "repo", "Hello-World", "perPage", 5));
            assertEquals(sent, inv.<Map<String, Object>>getArgument(3));
            return "filtered-sample";
        });
        var output = (AgentToolOutput) run.execute(code, args, user, true);
        String receipt = AgentJson.write(output.modelData());
        assertFalse(receipt.contains("filtered-sample"));
        var evidence = JsonMapper.builder().build().readTree(run.mcpEvidence(code, receipt));
        String expected = switch (action) {
            case "get_commits" -> "PR #42 · 提交记录";
            case "get" -> "PR #42 · 详情";
            case "list_commits" -> "提交记录";
            default -> "拉取请求列表";
        };
        assertEquals("GitHub · octocat/Hello-World · " + expected, evidence.path("来源").stringValue());
        assertEquals("filtered-sample", evidence.path("外部只读数据").stringValue());
        assertEquals(name, api.setting().getData().calls().getFirst().remoteTool());
        admin.grant(id, new Grant(3, List.of()));
        assertNull(run.mcpEvidence(code, receipt));
        assertThrows(BusinessException.class, () -> run.execute(code, args, user, true));
        verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
    }

    @Test
    void explicitAgentGrantRequiresIndividualInvocationAndRevocationInvalidatesReceipts() {
        long id = github();
        String code = registry.mcpDefinitions().getFirst().code();
        var user = ToolExecutionContext.of(71L, 7L);
        assertTrue(registry.interactiveRun(user, true).forAgent(61L, null, user).availableTools(null).isEmpty());
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) values(7,61,0,?,1)",
                AgentJson.write(List.of(code)));
        assertFalse(registry.legacyRun(user).forAgent(61L, null, user).isAllowed(code, null));
        assertFalse(registry.interactiveRun(user, true).forAgent(61L, 1L, user).isAllowed(code, null));
        login(7, "ai:agent:run", "ai:mcp:debug");
        assertFalse(registry.interactiveRun(user, false).forAgent(61L, null, user).isAllowed(code, null));
        login(7, "ai:agent:run", "ai:mcp:invoke");
        var run = registry.interactiveRun(user, true).forAgent(61L, null, user);
        assertTrue(run.hasHighRisk(List.of(code)));
        assertEquals(List.of("ALWAYS", "FIRST"), registry.mcpCandidates().stream()
                .filter(candidate -> code.equals(candidate.code())).findFirst().orElseThrow().approvalOptions());
        assertFalse(run.describeTools().contains("test-token-seven"));
        assertTrue(run.describeTools().contains("octocat/Hello-World"));
        when(remote.invoke(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            inv.<Runnable>getArgument(4).run();
            return "Issue #71";
        });
        assertThrows(BusinessException.class, () -> run.execute(code, Map.of("perPage", 3), user));
        var output = (AgentToolOutput) run.execute(code, Map.of("perPage", 3), user, true);
        String receipt = AgentJson.write(output.modelData());
        assertFalse(receipt.contains("Issue #71"));
        assertTrue(run.mcpEvidence(code, receipt).contains("Issue #71"));
        assertNull(registry.interactiveRun(user, true).forAgent(61L, null, user).mcpEvidence(code, receipt));
        login(7, "ai:agent:run");
        assertNull(run.mcpEvidence(code, receipt));
        login(7, ALL);
        var audit = api.setting().getData().calls().getFirst();
        assertEquals("MCP_AGENT", audit.toolCode());
        assertEquals("list_issues", audit.remoteTool());
        assertTrue(admin.probe(id, 3).getData().success());
        assertEquals(code, registry.mcpDefinitions().getFirst().code());
        admin.grant(id, new Grant(4, List.of()));
        assertThrows(BusinessException.class, () -> run.checkReplay(code, user));
        assertNull(run.mcpEvidence(code, receipt));
        admin.grant(id, new Grant(5, List.of("list_issues"), "octocat/Hello-World"));
        String next = registry.mcpDefinitions().getFirst().code();
        assertFalse(code.equals(next));
        assertTrue(registry.interactiveRun(user, true).forAgent(61L, null, user).availableTools(null).isEmpty());
        admin.grant(id, new Grant(6, List.of("list_issues"), "octocat/example"));
        assertFalse(next.equals(registry.mcpDefinitions().getFirst().code()));
        verify(remote, times(1)).invoke(any(), any(), any(), any(), any());
    }

    @Test
    void agentDirectoryDoesNotRevealOtherRepositoriesToReaders() {
        github();
        var config = new AiAgentConfig();
        config.setId(61L);
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        config.setAgentCode("chat-test");
        var agents = mock(AiAgentConfigService.class);
        when(agents.getById(61L)).thenReturn(config);
        var views = new AgentToolCatalogService(registry, catalog, agents, JsonMapper.builder().build());
        String code = views.candidates(config).getFirst().code();
        assertTrue(views.get(61L).tools().isEmpty());
        jdbc.update("insert into ai_agent_access(tenant_id,agent_id,user_id,grants_json,revision) values(7,61,0,?,1)",
                AgentJson.write(List.of(code)));
        login(7, "ai:agent:query", "ai:agent:run");
        assertTrue(views.get(61L).tools().isEmpty());
        login(7, "ai:agent:query", "ai:agent:run", "ai:mcp:invoke");
        assertEquals(code, views.get(61L).tools().getFirst().definition().code());
        assertFalse(AgentJson.write(views.list()).contains("octocat"));
    }

    private long prepareOnline() {
        admin.create(ORDER_SERVICE);
        long id = Long.parseLong(only().id());
        when(remote.probe(any(), eq("test-token-seven"))).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return List.of(ORDERS, RECEIPT, REJECTED);
        });
        tx.executeWithoutResult(status -> assertTrue(admin.probe(id, 1).getData().success()));
        assertTrue(only().grants().isEmpty());
        assertEquals(3, only().tools().size());
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(2, List.of("transfer"))));
        admin.grant(id, new Grant(2, List.of(ORDERS.name(), RECEIPT.name())));
        return id;
    }

    @Test
    void credentialsAreEncryptedWriteOnlyAndBoundToTheTenantAndEndpoint() {
        assertThrows(BusinessException.class, () -> admin.create(new Save("ERP", "冲突", ADDRESS, null, "x", null)));
        assertThrows(BusinessException.class, () -> admin.create(new Save("X", "本地", "http://localhost", null, "x", null)));
        admin.create(ORDER_SERVICE);
        long id = Long.parseLong(only().id());
        assertThrows(BusinessException.class, () -> admin.create(ORDER_SERVICE));
        assertFalse(AgentJson.write(ORDER_SERVICE).contains("test-token-seven"));
        assertFalse(AgentJson.write(only()).contains("test-token-seven"));
        var cipher = jdbc.queryForObject("select credential_cipher from ai_mcp_service", String.class);
        assertTrue(cipher.startsWith("ENCv1:"));
        assertFalse(cipher.contains("test-token-seven"));
        assertThrows(BusinessException.class, () -> admin.edit(id,
                new Save("ORDERS", "地址变更", "https://new.example.com/mcp", null, null, 1)));
        login(8, ALL);
        assertTrue(admin.list().getData().services().isEmpty());
        assertThrows(BusinessException.class, () -> admin.remove(id, 1));
        assertThrows(BusinessException.class, () -> admin.probe(id, 1));
        admin.create(ORDER_SERVICE);
        jdbc.update("update ai_mcp_service set credential_cipher=? where tenant_id=8", cipher);
        assertFalse(admin.probe(Long.parseLong(only().id()), 1).getData().success());
        assertEquals("CREDENTIAL", api.setting().getData().calls().getFirst().resultCode());
        verifyNoInteractions(remote);
    }

    /** 仅调整超时保持已启用回执和密文不变。变更地址等其他字段仍走清空授权的路径。 */
    @Test
    void changingOnlyTimeoutKeepsReceiptAndQuota() {
        long id = prepareOnline();
        assertEquals(6, only().effectiveTimeoutSeconds());
        api.change(new Change("ORDERS", api.setting().getData().revision(), Long.toString(id), 3));
        var cipher = jdbc.queryForObject("select credential_cipher from ai_mcp_service where id=?", String.class, id);
        var count = jdbc.queryForObject("select call_count from ai_mcp_setting where tenant_id=7", Integer.class);
        for (int invalid : List.of(0, 61, -1)) {
            assertThrows(BusinessException.class,
                    () -> admin.edit(id, new Save("ORDERS", "订单", ADDRESS, 11L, null, 3, invalid)));
        }
        admin.edit(id, new Save("ORDERS", "订单", ADDRESS, 11L, null, 3, 60));
        assertTrue(api.setting().getData().active());
        assertEquals(60, api.setting().getData().timeoutSeconds());
        assertEquals(cipher, jdbc.queryForObject("select credential_cipher from ai_mcp_service where id=?", String.class, id));
        assertEquals(count, jdbc.queryForObject("select call_count from ai_mcp_setting where tenant_id=7", Integer.class));
        when(remote.lookupManaged(any(), eq("test-token-seven"), eq(RECEIPT), eq(DIGEST), any())).thenAnswer(inv -> {
            assertEquals(60, inv.<Server>getArgument(0).effectiveTimeoutSeconds());
            return new Receipt(true, "已处理");
        });
        assertTrue(api.receipt(REQUEST).getData().available());
        assertNull(api.setting().getData().calls().getFirst().timeoutDetail());
        admin.edit(id, new Save("ORDERS", "新地址", "https://new.example.com/mcp", 11L, "rotated", 4, 1));
        assertEquals(1, only().effectiveTimeoutSeconds());
        assertTrue(only().grants().isEmpty());
        assertFalse(api.setting().getData().active());
    }

    @Test
    void managedReceiptUsesExplicitBindingAndInvalidatesOldSnapshots() {
        long id = prepareOnline();
        var profile = api.setting().getData();
        assertEquals(1, profile.revision());
        var option = profile.options().stream().filter(o -> "ORDERS".equals(o.code())).findFirst().orElseThrow();
        assertThrows(BusinessException.class, () -> api.change(new Change("ORDERS", profile.revision())));
        api.change(new Change(option.code(), profile.revision(), option.serviceId(), option.serviceRevision()));
        when(remote.lookupManaged(any(), eq("test-token-seven"), eq(RECEIPT), eq(DIGEST), any()))
                .thenReturn(new Receipt(true, "已处理"));
        assertTrue(api.receipt(REQUEST).getData().available());
        assertThrows(BusinessException.class, () -> admin.edit(id, new Save("ORDERS", "改名", ADDRESS, 11L, null, 1)));
        admin.edit(id, new Save("ORDERS", "改名", ADDRESS, 11L, null, 3));
        assertFalse(api.setting().getData().active());
        assertTrue(only().tools().isEmpty());
        assertTrue(only().grants().isEmpty());
        assertTrue(admin.probe(id, 4).getData().success());
        admin.edit(id, new Save("ORDERS", "新地址", "https://new.example.com/mcp", null, "rotated", 5));
        when(remote.probe(any(), eq("rotated"))).thenReturn(List.of(ORDERS));
        assertTrue(admin.probe(id, 6).getData().success());
        admin.remove(id, 7);
        assertTrue(admin.list().getData().services().isEmpty());
        assertEquals(0, jdbc.queryForObject("select count(credential_cipher) from ai_mcp_service", Integer.class));
        admin.create(ORDER_SERVICE);
        assertTrue(only().grants().isEmpty());
        assertThrows(BusinessException.class, () -> admin.grant(id, new Grant(1, List.of(ORDERS.name()))));
    }

    @Test
    void reportRevocationDuringExecutionAndStaleDiscoveryAreRejected() {
        long id = prepareOnline();
        when(remote.report(any(), any(), eq(ORDERS), any())).thenAnswer(inv -> {
            inv.getArgument(3, Runnable.class).run();
            admin.grant(id, new Grant(3, List.of()));
            assertEquals(4, jdbc.queryForObject("select revision from ai_mcp_service where id=?", Integer.class, id));
            return "旧结果";
        });
        var result = admin.report(id, 3, ORDERS.name()).getData();
        assertFalse(result.success());
        verify(remote).report(any(), any(), eq(ORDERS), any());
        assertFalse(result.message().contains("旧结果"));
        assertFalse(admin.report(id, 4, ORDERS.name()).getData().success());
        assertThrows(BusinessException.class, () -> admin.report(id, 4, "transfer"));
        when(remote.probe(any(), eq("test-token-seven"))).thenAnswer(inv -> {
            admin.remove(id, 4);
            return List.of(ORDERS);
        });
        assertFalse(admin.probe(id, 4).getData().success());
        assertTrue(admin.list().getData().services().isEmpty());
    }

    @Test
    void changedToolContractDropsGrantAndNewToolsStayDisabled() {
        long id = prepareOnline();
        when(remote.probe(any(), eq("test-token-seven"))).thenReturn(List.of(
                new Tool(ORDERS.name(), ORDERS.title(), null, "new-hash"), RECEIPT,
                new Tool(McpTools.INVENTORY, "库存", null, "inventory")));
        assertTrue(admin.probe(id, 3).getData().success());
        assertEquals(List.of(RECEIPT.name()), only().grants());
        properties.setEnabled(false);
        assertFalse(admin.probe(id, 4).getData().success());
        admin.grant(id, new Grant(4, List.of()));
        assertTrue(only().grants().isEmpty());
    }

    @Test
    void separatesRegistrationGrantsAndUse() {
        long id = prepareOnline();
        login(7, "ai:mcp:query", "ai:mcp:manage");
        assertEquals(null, only().endpoint());
        assertThrows(AccessDeniedException.class, () -> admin.create(ORDER_SERVICE));
        assertThrows(AccessDeniedException.class, () -> admin.remove(id, 3));
        assertThrows(AccessDeniedException.class, () -> admin.probe(id, 3));
        assertThrows(AccessDeniedException.class, () -> admin.report(id, 3, ORDERS.name()));
        login(7, "ai:mcp:query", "ai:mcp:report");
        assertThrows(AccessDeniedException.class, () -> admin.grant(id, new Grant(3, List.of())));
        when(remote.report(any(), any(), eq(ORDERS), any())).thenReturn("待处理 2 笔");
        assertTrue(admin.report(id, 3, ORDERS.name()).getData().success());
    }

    @Test
    void revokeAfterHandshakeSuppressesManagedReceiptAndClearsBinding() {
        long id = prepareOnline();
        api.change(new Change("ORDERS", api.setting().getData().revision(), Long.toString(id), 3));
        when(remote.lookupManaged(any(), any(), eq(RECEIPT), eq(DIGEST), any())).thenAnswer(inv -> {
            inv.getArgument(4, Runnable.class).run();
            admin.grant(id, new Grant(3, List.of(ORDERS.name())));
            return new Receipt(true, "旧回执");
        });
        var result = api.receipt(REQUEST).getData();
        assertFalse(result.available());
        assertFalse(result.message().contains("旧回执"));
        assertFalse(api.setting().getData().active());
        assertEquals(List.of(ORDERS.name()), only().grants());
    }

    @Test
    void removingManagedServiceCannotUnbindLaterDeploymentWithSameCode() {
        long id = prepareOnline();
        var legacy = new Server(7L, "ORDERS", "预置接收方", 11L, ADDRESS);
        properties.setServers(List.of(legacy));
        doReturn("legacy-token").when(properties).token(legacy);
        var profile = api.setting().getData();
        assertEquals(1, profile.options().size());
        assertThrows(BusinessException.class, () -> api.change(new Change("ORDERS", profile.revision(), Long.toString(id), 3)));
        api.change(new Change("ORDERS", profile.revision()));
        assertTrue(api.setting().getData().active());
        admin.remove(id, 3);
        assertTrue(api.setting().getData().active());
    }

    @Test
    void defaultDeploymentAllowsExplicitOnlineGrantButNoPreconfiguredConnections() {
        properties.setEnabled(null);
        assertFalse(api.setting().getData().active());
        assertTrue(api.setting().getData().options().isEmpty());
        long id = prepareOnline();
        assertEquals(1, api.setting().getData().options().size());
        when(remote.report(any(), any(), eq(ORDERS), any())).thenReturn("模拟汇总");
        assertTrue(admin.report(id, 3, ORDERS.name()).getData().success());
        for (int i = 0; i < 4; i++) assertTrue(admin.report(id, 3, ORDERS.name()).getData().success());
        assertFalse(admin.probe(id, 3).getData().success());
        assertEquals("LIMITED", api.setting().getData().calls().getFirst().resultCode());
    }
}
