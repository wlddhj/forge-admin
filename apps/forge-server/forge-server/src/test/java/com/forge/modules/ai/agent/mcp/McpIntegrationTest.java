package com.forge.modules.ai.agent.mcp;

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
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.ai.controller.admin.AiMcpController;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiMcpMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 使用生产租户、数据权限、事务、工具策略与方法权限，外部边界用模拟端替代。 */
class McpIntegrationTest {
    private static final String REQUEST = "{\"instanceId\":\"41\",\"recordId\":\"51\"}";
    private static final Server LOCAL = new Server(7L, "ERP", "回执", 11L, "https://local.example/mcp");
    private static final Server OTHER = new Server(8L, "ERP", "另一个租户", 19L, "https://other.example/mcp");
    private static final String DIGEST = "a".repeat(64);
    private static final String[] ALL = {"ai:mcp:query", "ai:mcp:manage", "ai:mcp:use",
            "workflow:instance:query", "workflow:callback:query"};
    private final McpProperties properties = spy(new McpProperties());
    private final McpClient remote = mock(McpClient.class);
    private final McpReceiptSource proof = mock(McpReceiptSource.class);
    private AiMcpController api;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;

    @BeforeEach
    void prepare() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-mcp-h2.sql")).execute(data);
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
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiMcpMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiAgentConfigMapper.class);
        session.getConfiguration().addMapper(AiAgentAccessMapper.class);
        var configs = session.getMapper(AiAgentConfigMapper.class);
        var policy = new AgentAccessPolicy(session.getMapper(AiAgentAccessMapper.class), null, null, tenants, null);
        var registry = new ToolRegistry(List.of(), null, null, policy);
        var definition = mock(AgentDefinition.class);
        when(definition.spec()).thenReturn(new AgentDefinition.Spec(McpReceiptSource.AGENT_CODE, "诊断",
                McpReceiptSource.SOURCE, "workflow-instance", "排查", List.of(McpReceiptSource.TOOL), 2, 1, 35));
        var json = JsonMapper.builder().build();
        var catalog = new AgentCatalog(List.of(definition), configs, json);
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
        var service = new McpService(tenants, properties, session.getMapper(AiMcpMapper.class), configs, catalog,
                registry, beans.getBeanProvider(McpReceiptSource.class), remote, json);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var proxy = new ProxyFactory(service);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        var controller = new ProxyFactory(new AiMcpController((McpService) proxy.getProxy()));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiMcpController) controller.getProxy();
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

    @Test
    void fixedWindowPersistsAcrossDisableAndReenable() {
        api.change(new Change("ERP", 0));
        for (int i = 0; i < 6; i++) assertTrue(api.receipt(REQUEST).getData().available());
        api.change(new Change(null, 1));
        api.change(new Change("ERP", 2));
        assertFalse(api.receipt(REQUEST).getData().available());
        assertEquals("LIMITED", api.setting().getData().calls().getFirst().resultCode());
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
}
