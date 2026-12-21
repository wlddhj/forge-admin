package com.forge.integration;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Job;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Switch;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 回归岗位权限、额度、证据和窗口，在统一调度器下运行原有试点用例。 */
class BotPilotIntegrationTest extends ScheduleTestSupport {
    private Execution last() {
        return api.history(id, 1, 20).getData().getList().getFirst();
    }

    private Job job() {
        return api.list("", "", 1, 20).getData().getList().getFirst();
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
        assertTrue(access.canUse(id, result.id()));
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
        assertFalse(access.canUse(id, result.id()));
        assertThrows(BusinessException.class, () -> api.draft(id, result.id()));
    }


    @Test
    void removedTemplateReleasesTheQueuedAttemptAndNeverFallsBackToAnotherExecutor() {
        api.toggle(id, new Switch(1, true));
        now = now.plusMinutes(1);
        botSource.registerDue();
        assertEquals("RESERVED", last().budgetState());
        jdbc.update("UPDATE ai_bot SET template_code='retired-template' WHERE id=?", id);
        worker.poll();
        assertEquals("FAILED", last().state());
        assertEquals("RELEASED", last().budgetState());
        assertEquals("PAUSED", job().state());
        assertNull(job().capabilities());
        assertFalse(access.canUse(id, last().id()));
        assertThrows(BusinessException.class, () -> api.trial(id, new Version(job().revision())));
        verifyNoInteractions(llm, github);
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
        var claim = queue.claim(new Route(TENANT, id, last().id()));
        queue.started(claim, 987L);
        queue.toggle(id, 2, false);
        queue.complete(claim, "迟到的内容", "完成", false, null);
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
                "10:00", "10:00", 1, 0, null, null)));
        assertThrows(BusinessException.class, () -> api.create(new Settings("换入口", "conversational-assistant",
                "10:00", 1, null, null, 1, 0, null, null)));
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
            var route = new Route(TENANT, id, executions.pending(now).getFirst().getId());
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
}
