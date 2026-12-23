package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.mybatis.permission.DataPermissionRuleFactoryImpl;
import com.forge.framework.mybatis.permission.DataPermissionRuleHandler;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.controller.admin.BusinessAiEntryController;
import com.forge.modules.ai.controller.admin.BusinessAiEntryController.Change;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.BusinessAiEntryService;
import com.forge.modules.system.dto.config.ConfigQueryRequest;
import com.forge.modules.system.dto.config.ConfigRequest;
import com.forge.modules.system.mapper.SysConfigMapper;
import com.forge.modules.system.service.SysConfigService;
import com.forge.modules.system.service.impl.SysConfigServiceImpl;
import com.forge.modules.workflow.framework.ai.WorkflowAiSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.forge.modules.system.service.SysConfigService.BUSINESS_AI_ENTRY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 两套独立的 Mapper、事务和方法权限代理共用一个隔离数据库。没有模型客户端或运行时依赖。 */
class BusinessAiEntryIntegrationTest {
    private static final String QUERY = "ai:model:query";
    private static final String WRITE = "ai:model:config";
    private final TenantProperties tenants = new TenantProperties();
    private final AiModuleConfig deployment = new AiModuleConfig();
    private final DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    private final JdbcTemplate db = new JdbcTemplate(source);
    private SysConfigService settings;
    private BusinessAiEntryController first;
    private BusinessAiEntryController second;

    @BeforeEach
    void setup() throws Exception {
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("sys_config", "ai_model_config"));
        db.execute("""
                CREATE TABLE sys_config(id bigint auto_increment primary key, config_key varchar(100) unique, config_value varchar(500),
                  config_name varchar(100), config_group varchar(50), config_type varchar(50), remark varchar(255),
                  is_system tinyint default 1, status tinyint default 1, deleted tinyint default 0,
                  create_time datetime, update_time datetime)
                """);
        db.execute("""
                CREATE TABLE ai_model_config(id bigint primary key, model_code varchar(60), model_type varchar(20),
                  api_endpoint varchar(255), api_key varchar(255), status tinyint, deleted tinyint)
                """);
        db.update("INSERT INTO sys_config(id,config_key,config_value) VALUES(1,?,'true'),(2,'regular','text')", BUSINESS_AI_ENTRY);
        first = node();
        second = node();
        login(2, QUERY, WRITE);
    }

    private BusinessAiEntryController node() throws Exception {
        var mybatis = new MybatisPlusConfig(new DataPermissionRuleHandler(new DataPermissionRuleFactoryImpl(List.of())));
        var plugin = mybatis.mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(new MybatisConfiguration());
        factory.setDataSource(source);
        factory.setPlugins(plugin);
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiModelConfigMapper.class);
        session.getConfiguration().addMapper(SysConfigMapper.class);
        var mapper = session.getMapper(SysConfigMapper.class);
        var system = new SysConfigServiceImpl(mapper);
        ReflectionTestUtils.setField(system, "baseMapper", mapper);
        var tx = new TransactionInterceptor();
        tx.setTransactionManager(new DataSourceTransactionManager(source));
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var writer = new ProxyFactory(system);
        writer.addAdvice(tx);
        settings = (SysConfigService) writer.getProxy();
        var service = new BusinessAiEntryService(deployment, settings, session.getMapper(AiModelConfigMapper.class),
                new AiSharedConfigAccess(tenants));
        var controller = new ProxyFactory(new BusinessAiEntryController(service));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        return (BusinessAiEntryController) controller.getProxy();
    }

    private void login(int account, String... permissions) {
        TenantContextHolder.setTenantId(7L);
        var user = new UserContext();
        user.setAccountType(account);
        user.setUserId(11L);
        user.setTenantId(7L);
        UserContext.set(user);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("operator", null, permissions));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        UserContext.clear();
        SecurityContextHolder.clearContext();
    }

    private boolean enabled(BusinessAiEntryController node) {
        var response = new MockHttpServletResponse();
        var status = node.status(response).getData();
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals(1, status.getClass().getRecordComponents().length);
        return status.businessAiEnabled();
    }

    private void seed() {
        db.update("INSERT INTO ai_model_config VALUES (1,'model','text','https://api.invalid/v1/chat/completions',NULL,1,0)");
    }

    @Test
    void minimumProjectionAndLastModelChanges() {
        login(0, "workflow:instance:start");
        assertFalse(enabled(first));
        seed();
        assertFalse(enabled(first));
        for (String invalid : List.of("", "  ", "\t\n", "****1234", "  ****", "\t****1234")) {
            db.update("UPDATE ai_model_config SET api_key=?", invalid);
            assertFalse(enabled(first));
        }
        // 故意使用不可解密的模拟值，状态查询只检查列存在性，不能反序列化或发起探测。
        db.update("UPDATE ai_model_config SET api_key='ENCv1:invalid'");
        assertTrue(enabled(second));
        for (String invalid : List.of("status=0", "deleted=1", "model_type='multimodal'", "model_code=' '",
                "api_endpoint=NULL", "api_endpoint='file:///test'", "api_endpoint='http://'", "api_endpoint='https:///v1'")) {
            db.update("UPDATE ai_model_config SET " + invalid);
            assertFalse(enabled(first), invalid);
            db.update("UPDATE ai_model_config SET model_code='model',deleted=0,status=1,model_type='text',api_endpoint='http://localhost:9000'");
            assertTrue(enabled(second));
        }
        deployment.setEnabled(false);
        assertFalse(enabled(first));
        deployment.setEnabled(true);
        db.update("DELETE FROM ai_model_config");
        assertFalse(enabled(second));
        assertEquals(Boolean.TRUE, settings.businessAiPreference());
    }

    @Test
    void configListShowsOnlyValidatedManualStateEvenWithoutATextModel() {
        login(0, "system:config:list");
        var query = new ConfigQueryRequest();
        query.setConfigKey(BUSINESS_AI_ENTRY);
        assertFalse(enabled(first));
        assertEquals("true", settings.pageConfigs(query).getRecords().getFirst().getConfigValue());
        assertThrows(AccessDeniedException.class, () -> first.setting(new MockHttpServletResponse()));
        assertNull(settings.getConfigDetail(1L).getConfigValue());
        assertNull(settings.getConfigValueByKey(BUSINESS_AI_ENTRY));

        db.update("UPDATE sys_config SET config_value='false' WHERE id=1");
        assertEquals("false", settings.pageConfigs(query).getRecords().getFirst().getConfigValue());
        for (String invalid : List.of("config_value='unexpected'", "is_system=0", "status=0")) {
            db.update("UPDATE sys_config SET " + invalid + " WHERE id=1");
            assertNull(settings.pageConfigs(query).getRecords().getFirst().getConfigValue(), invalid);
            db.update("UPDATE sys_config SET config_value='true',is_system=1,status=1 WHERE id=1");
        }

        query.setConfigKey("regular");
        assertEquals("text", settings.pageConfigs(query).getRecords().getFirst().getConfigValue());
    }

    @Test
    void genericBooleanSettingsRequireCanonicalValuesAcrossWritePaths() {
        var request = new ConfigRequest();
        request.setConfigName("模型故障转移");
        request.setConfigKey("ai.model.fallback-enabled");
        request.setConfigType("boolean");
        request.setConfigValue("1");
        assertEquals(400, assertThrows(BusinessException.class, () -> settings.addConfig(request)).getCode());
        request.setConfigValue("true");
        settings.addConfig(request);
        String key = request.getConfigKey();
        assertEquals("true", settings.getConfigValueByKey(key));

        request.setId(db.queryForObject("SELECT id FROM sys_config WHERE config_key=?", Long.class, key));
        request.setConfigValue("0");
        assertThrows(BusinessException.class, () -> settings.updateConfig(request));
        assertThrows(BusinessException.class, () -> settings.updateValueByKey(key, "0"));
        assertEquals("true", settings.getConfigValueByKey(key));
        request.setConfigValue("false");
        settings.updateConfig(request);
        assertEquals("false", settings.getConfigDetail(request.getId()).getConfigValue());
        assertTrue(settings.updateValueByKey(key, "true"));

        // 数字配置仍可保存 0 和 1，按键写入使用变更后的类型。
        request.setConfigType("number");
        request.setConfigValue("0");
        settings.updateConfig(request);
        assertEquals("0", settings.getConfigValueByKey(key));
        assertTrue(settings.updateValueByKey(key, "1"));
        assertEquals("1", settings.getConfigValueByKey(key));
    }

    @Test
    void reservesGenericPathsAndEnforcesBothAuthoritiesAndPlatformIdentity() {
        var change = new Change(true, false);
        login(0, "system:config:edit");
        assertThrows(AccessDeniedException.class, () -> first.setting(new MockHttpServletResponse()));
        assertThrows(AccessDeniedException.class, () -> first.update(change));
        assertNull(settings.getConfigValueByKey(BUSINESS_AI_ENTRY));
        assertNull(settings.getConfigDetail(1L).getConfigValue());
        assertEquals("text", settings.getConfigValueByKey("regular"));
        var request = new ConfigRequest();
        request.setId(2L);
        request.setConfigKey(" AI.BUSINESS.ENTRY.ENABLED ");
        assertThrows(BusinessException.class, () -> settings.addConfig(request));
        assertThrows(BusinessException.class, () -> settings.updateConfig(request));
        assertThrows(BusinessException.class, () -> settings.updateValueByKey(BUSINESS_AI_ENTRY, "false"));
        request.setId(1L);
        request.setConfigKey("renamed");
        assertThrows(BusinessException.class, () -> settings.updateConfig(request));
        assertThrows(BusinessException.class, () -> settings.deleteConfigs(List.of(2L, 1L)));
        assertEquals("text", settings.getConfigValueByKey("regular"));
        login(2, QUERY);
        assertFalse(first.setting(new MockHttpServletResponse()).getData().canEdit());
        assertThrows(AccessDeniedException.class, () -> first.update(change));
        login(2, WRITE);
        assertThrows(AccessDeniedException.class, () -> first.update(change));
        login(1, QUERY, WRITE);
        assertFalse(first.setting(new MockHttpServletResponse()).getData().canEdit());
        assertEquals(403, assertThrows(BusinessException.class, () -> first.update(change)).getCode());
        tenants.setEnable(false);
        assertTrue(first.setting(new MockHttpServletResponse()).getData().canEdit());
        assertFalse(first.update(change).getData().manualEnabled());
        assertEquals(409, assertThrows(BusinessException.class, () -> second.update(change)).getCode());
    }

    @Test
    void failClosedForBrokenSettings() {
        seed();
        db.update("UPDATE ai_model_config SET api_key='test'");
        for (String value : List.of("config_value='TRUE'", "status=0", "is_system=0", "deleted=1")) {
            db.update("UPDATE sys_config SET " + value + " WHERE id=1");
            assertFalse(enabled(first));
            assertNull(second.setting(new MockHttpServletResponse()).getData().manualEnabled());
            assertThrows(BusinessException.class, () -> first.update(new Change(false, true)));
            db.update("UPDATE sys_config SET config_value='true',status=1,is_system=1,deleted=0 WHERE id=1");
        }
        db.update("DELETE FROM sys_config WHERE id=1");
        assertFalse(enabled(second));
    }

    @Test
    void concurrentWritersAcrossNodesHaveOneWinnerAndAConsistentRead() throws Exception {
        seed();
        db.update("UPDATE ai_model_config SET api_key='test'");
        assertTrue(enabled(first));
        assertTrue(enabled(second));
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writes = List.of(first, second).stream().map(node -> pool.submit(() -> {
                login(2, QUERY, WRITE);
                try {
                    assertTrue(go.await(5, TimeUnit.SECONDS));
                    node.update(new Change(true, false));
                    return 200;
                } catch (BusinessException conflict) {
                    return conflict.getCode();
                } finally {
                    clear();
                }
            })).toList();
            go.countDown();
            int a = writes.getFirst().get(10, TimeUnit.SECONDS);
            int b = writes.getLast().get(10, TimeUnit.SECONDS);
            assertEquals(Set.of(200, 409), Set.of(a, b));
        }
        assertFalse(enabled(first));
        assertFalse(enabled(second));
        second.update(new Change(false, true));
        assertTrue(enabled(first));
    }

    @Test
    void workflowSettingsSurviveManualEditsButCannotBeAddedOrRemovedWhileOff() {
        var guard = new WorkflowAiSettings(new ObjectMapper(), () -> false);
        String model = """
                {"nodeConfig":{"nodeKey":"g","type":4,"callAi":"1","extendConfig":{"aiRouting":{"prompt":"old"}},
                  "conditionNodes":[{"childNode":{"nodeKey":"a","type":1,"nodeName":"审批",
                  "extendConfig":{"aiApproval":{"enabled":true}}}}]}}
                """;
        guard.check(model, model.replace("审批", "人工复核"));
        guard.check(null, "{\"nodeConfig\":{\"type\":0}}");
        assertThrows(BusinessException.class, () -> guard.check(null, model));
        assertThrows(BusinessException.class, () -> guard.check(model, "{}"));
        assertThrows(BusinessException.class, () -> guard.check(model, model.replace("old", "new")));
        assertThrows(BusinessException.class, () -> guard.check(model, model.replace("true", "false")));
        assertThrows(BusinessException.class, () -> guard.check(model, model.replace("callAi", "removed")));
    }
}
