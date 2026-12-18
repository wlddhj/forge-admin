package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.framework.ai.WorkflowDiagnosisAgentAdapter;
import com.forge.modules.workflow.framework.ai.WorkflowReceiptSource;
import com.forge.modules.workflow.mapper.WfBusinessCallbackMapper;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.EvidenceAccess;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证显式业务范围。临时 H2 只建取证所需列，意外读取地址、密钥或响应正文会失败。 */
class WorkflowReceiptSourceTest {
    private WorkflowReceiptSource source;
    private JdbcTemplate jdbc;
    private final ProcessInstanceResponse instance = new ProcessInstanceResponse();

    @BeforeEach
    void prepare() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(data);
        jdbc.execute("create table wf_business_callback (id bigint primary key, tenant_id bigint, "
                + "events varchar, process_key varchar, enabled int)");
        jdbc.execute("create table wf_callback_record (id bigint primary key, tenant_id bigint, callback_id bigint, "
                + "instance_id bigint, event_type varchar, create_time datetime, status varchar, http_status int, payload varchar)");
        jdbc.update("insert into wf_business_callback values (11,7,'instanceFinished','leave',1)");
        jdbc.update("""
                insert into wf_callback_record values
                  (51,7,11,41,'instanceFinished','2026-12-18 08:00:01','SUCCESS',204,'{"message":"已收到"}'),
                  (52,8,11,41,'instanceFinished','2026-12-18 08:00:02','SUCCESS',200,'other-tenant'),
                  (53,7,12,41,'instanceFinished','2026-12-18 08:00:02','SUCCESS',200,'other-callback'),
                  (54,7,11,42,'instanceFinished','2026-12-18 08:00:02','SUCCESS',200,'other-instance'),
                  (55,7,11,41,'taskCreated','2026-12-18 08:00:02','SUCCESS',200,'other-event')
                """);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(WfBusinessCallbackMapper.class);
        session.getConfiguration().addMapper(WfCallbackRecordMapper.class);
        var instances = mock(WfProcessInstanceService.class);
        instance.setId("41");
        instance.setProcessDefinitionKey("leave");
        instance.setEndTime(LocalDateTime.parse("2026-12-18T08:00:00"));
        when(instances.getInstanceById("41")).thenReturn(instance);
        source = new WorkflowReceiptSource(new TenantProperties(), instances,
                session.getMapper(WfBusinessCallbackMapper.class), session.getMapper(WfCallbackRecordMapper.class));
        var actor = new UserContext();
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("WORKFLOW_ADMIN");
        actor.setRoles(List.of(role));
        actor.setTenantId(7L);
        actor.setUserId(71L);
        UserContext.set(actor);
        TenantContextHolder.setTenantId(7L);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("测试", null,
                "workflow:instance:query", "workflow:callback:query"));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void onlyLatestMatchingTerminalDeliveryIsEligible() {
        assertEquals("68d2b68aa0765cbac8f4fc9f78739dd4e5dea895219c8c4dcb59d72275dbac8e",
                source.authorize(7, 11, 41, 51));
        for (long record : List.of(52L, 53L, 54L, 55L)) {
            assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, record));
        }
        jdbc.update("insert into wf_callback_record values (56,7,11,41,'instanceFinished',"
                + "'2026-12-18 08:00:01','FAILED',503,'newer')");
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 51));
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 56));
    }

    @Test
    void rejectsRevokedSubscriptionWrongProcessAndEarlierTermination() {
        instance.setEndTime(instance.getEndTime().plusSeconds(10));
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 51));
        instance.setEndTime(instance.getEndTime().minusSeconds(10));
        instance.setProcessDefinitionKey("another");
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 51));
        instance.setProcessDefinitionKey("leave");
        jdbc.update("update wf_business_callback set enabled=0");
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 51));
    }

    @Test
    void deniesDifferentTenantOrNonAdministrator() {
        assertThrows(BusinessException.class, () -> source.authorize(8, 11, 41, 51));
        UserContext.get().setRoles(List.of());
        assertThrows(BusinessException.class, () -> source.authorize(7, 11, 41, 51));
    }

    @Test
    void automaticDiagnosisCanOnlyUseLocalTools() {
        var adapter = new WorkflowDiagnosisAgentAdapter(new StaticListableBeanFactory().getBeanProvider(AgentRuntime.class));
        assertTrue(adapter.spec().toolCodes().contains(McpReceiptSource.TOOL.code()));
        var input = adapter.prepare(new EvidenceAccess(tool -> null, (answer, observed) -> null),
                new ToolExecutionContext(71L, 7L, McpReceiptSource.SOURCE, "workflow-instance", "41"));
        assertEquals(List.of("TERMINAL_DELIVERIES", "CALLBACK_SUBSCRIPTIONS"),
                input.tools().stream().map(tool -> tool.name()).toList());
    }
}
