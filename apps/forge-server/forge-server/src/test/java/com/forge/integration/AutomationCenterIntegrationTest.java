package com.forge.integration;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.schedule.AutomationCenterService;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.controller.admin.AutomationCenterController;
import com.forge.modules.ai.dto.agent.AutomationCenter.Kind;
import com.forge.modules.ai.dto.agent.AutomationCenter.Query;
import com.forge.modules.ai.dto.agent.AutomationCenter.State;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.ai.mapper.AutomationCenterMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 用生产租户拦截器、方法鉴权和真实分页 SQL 验证两张表的同号、计数、编辑与权限隔离。 */
class AutomationCenterIntegrationTest extends ScheduleTestSupport {
    private static final String CENTER = "ai:automation:query";
    private static final String BOT = "ai:bot:query";
    private static final String JOB = "ai:agent:job:list";
    private static final String READ = "ai:agent:query";
    private static final String EDIT = "ai:agent:job:config";
    private AutomationCenterController center;

    @BeforeEach
    void setupCenter() {
        var jobs = new JobAccess(session.getMapper(AiAgentJobMapper.class), session.getMapper(AiAgentJobExecutionMapper.class),
                tenants, mock(TenantApi.class), new AgentTaskActor(users, auth, tenants));
        var query = transactional(new AutomationCenterService(session.getMapper(AutomationCenterMapper.class), jobs, service));
        var secured = new ProxyFactory(new AutomationCenterController(query));
        secured.setProxyTargetClass(true);
        secured.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        center = (AutomationCenterController) secured.getProxy();
        login(REQUESTER, TENANT, CENTER, BOT, JOB, READ);
        jdbc.update("""
                INSERT INTO ai_agent_job(id, tenant_id, job_name, agent_code, team_code, cron_expression, input_template,
                  status, update_time, deleted) VALUES
                (?,7,'流程%指令','assistant',NULL,'cron','内部指令',1,'2026-12-20 08:00:00',0),
                (20,7,'团队任务',NULL,'team','cron','团队内容',0,'2026-12-20 07:00:00',0),
                (21,7,'已删任务','agent',NULL,'cron','已删除',1,NOW(),1),
                (22,8,'其他租户','agent',NULL,'cron','其他指令',1,NOW(),0)
                """, id);
        jdbc.update("""
                INSERT INTO ai_bot(tenant_id,owner_id,template_code,bot_name,first_time,interval_hours,daily_limit,deleted)
                VALUES (7,72,?,'同租户其他人','09:00',1,3,0),(8,71,?,'其他租户','09:00',1,3,0),
                       (7,71,?,'已删岗位','09:00',1,3,1)
                """, CODE, CODE, CODE);
        jdbc.update("UPDATE ai_bot SET update_time='2026-12-20 08:00:00' WHERE id=?", id);
    }

    @Test
    void mergesBeforePagingAndHydratesSameNumberInSeparateScopes() {
        var q = new Query();
        q.setPageSize(1);
        var page = center.list(q).getData();
        assertEquals(3, page.total());
        assertEquals(Map.of(Kind.AGENT, 1L, Kind.TEAM, 1L, Kind.BOT, 1L), page.counts());
        assertEquals(id, page.list().getFirst().job().id());
        assertNull(page.list().getFirst().bot());
        assertFalse(json.writeValueAsString(page).contains("inputTemplate"));
        q.setPageNum(2);
        var row = center.list(q).getData().list().getFirst();
        assertNull(row.job());
        assertEquals(id, row.bot().id());
        assertEquals(1, row.bot().revision());
        assertTrue(row.bot().capabilities().reportable());
        assertEquals(0, row.bot().occupied());
        q.setPageNum(3);
        assertEquals("team", center.list(q).getData().list().getFirst().job().teamCode());
        q.setPageNum(4);
        assertTrue(center.list(q).getData().list().isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot_execution", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_job_execution", Integer.class));
    }

    @Test
    void filtersAndCountsApplyToVisibleRowsOnly() {
        var q = new Query();
        q.setState(State.PAUSED);
        assertEquals(2, center.list(q).getData().total());
        q.setKind(Kind.BOT);
        var page = center.list(q).getData();
        assertEquals(1, page.total());
        assertEquals(Map.of(Kind.BOT, 1L, Kind.TEAM, 1L), page.counts());
        q.setState(State.ACTIVE);
        assertEquals(0, center.list(q).getData().total());
        q.setKind(null);
        q.setState(null);
        q.setKeyword(" 流程 ");
        assertEquals(2, center.list(q).getData().total());
        q.setKeyword("%");
        assertEquals(1, center.list(q).getData().total());
        q.setKeyword("内部指令");
        assertEquals(0, center.list(q).getData().total());
    }

    @Test
    void revocationAndTenantChangesAreEffectiveForCountsAndContent() {
        var q = new Query();
        login(REQUESTER, TENANT, BOT, JOB, READ);
        assertThrows(AccessDeniedException.class, () -> center.list(q));
        login(REQUESTER, TENANT, CENTER, READ);
        assertThrows(BusinessException.class, () -> center.list(q));
        login(REQUESTER, TENANT, CENTER, BOT, JOB);
        assertEquals(Map.of(Kind.BOT, 1L), center.list(q).getData().counts());
        q.setKind(Kind.AGENT);
        assertThrows(BusinessException.class, () -> center.list(q));
        login(REQUESTER, TENANT, CENTER, JOB, READ);
        q.setKind(null);
        assertEquals(2, center.list(q).getData().total());
        assertThrows(AccessDeniedException.class, () -> center.settings(id));
        login(REQUESTER, TENANT, CENTER, JOB, READ, EDIT);
        assertEquals("内部指令", center.settings(id).getBody().getData().inputTemplate());
        assertThrows(BusinessException.class, () -> center.settings(22L));
        assertThrows(BusinessException.class, () -> center.settings(21L));
        TenantContextHolder.setTenantId(8L);
        assertThrows(BusinessException.class, () -> center.list(q));
        login(72L, TENANT, CENTER, BOT);
        UserContext.get().setAccountType(2);
        assertEquals("同租户其他人", center.list(q).getData().list().getFirst().bot().botName());
        assertEquals(1, center.list(q).getData().total());
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> center.list(q));
    }
}
