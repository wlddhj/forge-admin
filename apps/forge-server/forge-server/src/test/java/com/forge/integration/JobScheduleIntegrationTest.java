package com.forge.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.job.AgentJobTask;
import com.forge.modules.ai.agent.job.AiAgentJobServiceImpl;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.job.JobExecutionQueue;
import com.forge.modules.ai.agent.job.JobWorker;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer;
import com.forge.modules.ai.agent.kernel.AgentRunEventBridge;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.controller.admin.AiAgentController;
import com.forge.modules.ai.controller.admin.AiAgentJobController;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import com.forge.modules.ai.dto.agent.JobExecution;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.service.AiAgentTeamService;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import com.forge.modules.system.api.SysJobApi;
import com.forge.modules.system.api.tenant.TenantApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 真实任务与岗位共用调度器，验证窗口、租户、运行编号、重试和原同步协议。 */
class JobScheduleIntegrationTest extends ScheduleTestSupport {
    private final ScheduleClock time = spy(new ScheduleClock());
    private JobAccess access;
    private JobExecutionQueue jobs;
    private JobWorker jobSource;
    private AgentJobTask quartz;
    private AiAgentJobController tasks;
    private AiAgentController details;
    private AiAgentJobServiceImpl configs;
    private AiAgentJobMapper jobMapper;

    @BeforeEach
    void setupJobs() {
        doAnswer(call -> now).when(time).now();
        jobMapper = session.getMapper(AiAgentJobMapper.class);
        var records = session.getMapper(AiAgentJobExecutionMapper.class);
        access = new JobAccess(jobMapper, records, tenants, mock(TenantApi.class), new AgentTaskActor(users, auth, tenants));
        jobs = transactional(new JobExecutionQueue(access, jobMapper, records, runs, todos, time, mock(CostAdmission.class)));
        quartz = new AgentJobTask(access, jobs);
        jobSource = new JobWorker(jobs, access, time, records, session.getMapper(AiAgentConfigMapper.class),
                mock(AiAgentTeamService.class), runner, new AgentProperties());
        configs = transactional(new AiAgentJobServiceImpl(jobMapper, mock(SysJobApi.class), jobSource, access, jobs));
        worker = new ScheduleDispatcher(List.of(botSource, jobSource), Runnable::run);
        var secured = new ProxyFactory(new AiAgentJobController(configs, jobs));
        secured.setProxyTargetClass(true);
        secured.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        tasks = (AiAgentJobController) secured.getProxy();
        var runService = new AiAgentRunServiceImpl(runs, session.getMapper(AiAgentRunStepMapper.class), todos,
                null, null, null, null, tenants, access);
        var runApi = new ProxyFactory(new AiAgentController(null, runService, null, runner, json, null, null, null));
        runApi.setProxyTargetClass(true);
        runApi.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        details = (AiAgentController) runApi.getProxy();
        jdbc.update("INSERT INTO ai_agent_config(agent_code,agent_name,graph_key,model_bindings) "
                + "VALUES ('scheduled','常规任务','conversational-assistant',?)", """
                {"decision":{"modelType":"text"}}
                """);
        jdbc.update("INSERT INTO ai_agent_job(id,tenant_id,job_name,agent_code,cron_expression,sys_job_id,input_template) "
                + "VALUES (?,7,'日报','scheduled','0 0 9 * * ?',871,'汇总 {date}'),(22,8,'日报','scheduled','0 0 9 * * ?',882,'另一租户')", id);
    }

    private JobExecution latest() {
        return tasks.history(id, 1, 20).getData().getList().getFirst();
    }

    private AiAgentJob listedJob() {
        var rows = (List<?>) tasks.list(null, null, null, 1, 10).getData().get("records");
        return (AiAgentJob) rows.getFirst();
    }

    private void assertHidden(long runId) {
        assertEquals(404, assertThrows(BusinessException.class, () -> details.getRun(runId)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> details.getSteps(runId)).getCode());
    }

    /** 历史运行和最近一次共享同一授权规则，详情与步骤分别复核，保留系统执行身份。 */
    @Test
    void requesterCanOpenBothHistoricalAndLatestRunButOtherUsersCannot() {
        answer();
        tasks.submit(id);
        worker.poll();
        long first = latest().runId();
        now = now.plusMinutes(1);
        tasks.submit(id);
        worker.poll();
        long second = latest().runId();
        assertTrue(first != second);
        assertEquals(second, listedJob().getLastRunId());
        assertTrue(listedJob().isLastRunReadable());
        assertTrue(tasks.history(id, 1, 20).getData().getList().stream().allMatch(JobExecution::runReadable));
        for (var runId : List.of(first, second)) {
            var detail = details.getRun(runId).getData();
            assertEquals(0L, detail.getUserId());
            assertEquals("受控任务结果", detail.getFinalAnswer());
            var steps = details.getSteps(runId).getData();
            assertFalse(steps.isEmpty());
            // 任务管理者可以查看执行步骤，不能通过个人对话进度入口读取系统任务。
            assertEquals(404, assertThrows(BusinessException.class, () -> details.getChatProgress(runId)).getCode());
            assertTrue(steps.stream().allMatch(step -> runId.equals(step.getRunId()) && TENANT == step.getTenantId()));
        }
        login(72, TENANT, "ai:agent:query", "ai:agent:job:run");
        assertFalse(latest().runReadable());
        assertFalse(listedJob().isLastRunReadable());
        assertHidden(first);
        assertHidden(second);
        login(REQUESTER, TENANT, "ai:agent:job:run");
        assertThrows(AccessDeniedException.class, () -> details.getRun(first));
        assertThrows(AccessDeniedException.class, () -> details.getSteps(first));
    }

    /** 类型 0 的租户管理员可读本租户任务。撤销角色后摘要仍在，详情和步骤立即拒绝。 */
    @Test
    void tenantAdminCanReadScheduledDetailsUntilTheRoleIsRemoved() {
        answer();
        jobs.schedule(id, TENANT, 871L, now);
        worker.poll();
        long runId = latest().runId();
        login(74, TENANT, "ai:agent:query");
        UserContext.get().setAccountType(0);
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        UserContext.get().setRoles(List.of(role));
        assertTrue(latest().runReadable());
        assertTrue(listedJob().isLastRunReadable());
        assertEquals(runId, details.getRun(runId).getData().getId());
        assertFalse(details.getSteps(runId).getData().isEmpty());
        TenantContextHolder.setTenantId(8L);
        assertHidden(runId);
        TenantContextHolder.setTenantId(TENANT);
        UserContext.get().setRoles(List.of());
        assertFalse(latest().runReadable());
        assertFalse(listedJob().isLastRunReadable());
        assertHidden(runId);
    }

    /** 周期任务没有发起人。平台管理身份以当前业务租户为准，不扩大至其他运行。 */
    @Test
    void platformAdministratorOnlySeesVerifiedRunsInSelectedTenant() {
        answer();
        jobs.schedule(id, TENANT, 871L, now);
        worker.poll();
        long runId = latest().runId();
        assertFalse(latest().runReadable());
        assertHidden(runId);
        login(73, 8, "ai:agent:query");
        UserContext.get().setAccountType(2);
        assertHidden(runId);
        TenantContextHolder.setTenantId(TENANT);
        assertTrue(latest().runReadable());
        assertTrue(listedJob().isLastRunReadable());
        assertEquals("SCHEDULED", details.getRun(runId).getData().getTriggerType());
        assertFalse(details.getSteps(runId).getData().isEmpty());
        jdbc.update("UPDATE ai_agent_run SET user_id=71 WHERE id=?", runId);
        assertHidden(runId);
        assertFalse(listedJob().isLastRunReadable());
        jdbc.update("UPDATE ai_agent_run SET user_id=0,trigger_type='BUSINESS' WHERE id=?", runId);
        assertHidden(runId);
        jdbc.update("UPDATE ai_agent_run SET trigger_type='SCHEDULED',conversation_id=12 WHERE id=?", runId);
        assertHidden(runId);
        jdbc.update("UPDATE ai_agent_run SET conversation_id=NULL WHERE id=?", runId);
        jdbc.update("UPDATE ai_agent_job_execution SET deleted=1 WHERE run_id=?", runId);
        assertHidden(runId);
        assertFalse(listedJob().isLastRunReadable());
    }

    private void answer() {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(call -> {
            ChatRequest input = call.getArgument(0);
            assertFalse(input.getContent().contains("{date}"));
            return response(Map.of("action", "final", "answer", "受控任务结果"));
        });
    }

    @Test
    void oldSynchronousContractUsesSameLifecycleAndNeverBorrowsTheClicker() {
        answer();
        var result = tasks.run(id).getData();
        assertEquals("SUCCEEDED", result.getStatus(), result.getErrorMsg());
        assertEquals(0L, result.getUserId());
        assertEquals("MANUAL", result.getTriggerType());
        assertEquals("受控任务结果", result.getFinalAnswer());
        assertEquals(result.getId(), jobMapper.selectById(id).getLastRunId());
        assertEquals(result.getId(), latest().runId());
        assertEquals("SUCCEEDED", latest().state());
        assertFalse(json.writeValueAsString(latest()).contains("受控任务结果"));
        assertEquals(REQUESTER, UserContext.getCurrentUserId());
        assertThrows(BusinessException.class, () -> tasks.run(id));
        assertEquals(1, tasks.history(id, 1, 20).getData().getTotal());
    }

    @Test
    void sameNumericIdsNeverMixBotBudgetWithJobCancellation() {
        long execution = tasks.submit(id).getData();
        long botExecution = api.trial(id, new Version(1)).getData();
        assertEquals(execution, botExecution);
        assertEquals(execution, tasks.submit(id).getData());
        tasks.cancel(id, execution);
        tasks.cancel(id, execution);
        assertEquals("CANCELLED", latest().state());
        assertEquals("QUEUED", executions.selectById(botExecution).getState());
        assertEquals("RESERVED", executions.selectById(botExecution).getBudgetState());
        api.cancel(id, botExecution);
        verifyNoInteractions(llm);
    }

    @Test
    void cronUsesTrustedFireSecondAndRestoresQuartzContext() {
        answer();
        var params = Map.<String, Object>of("agentJobId", id, "tenantId", 8, "userId", 33);
        var fire = Instant.parse("2026-12-16T00:59:00Z");
        TenantContextHolder.setIgnore(true);
        try {
            assertThrows(BusinessException.class, () -> quartz.executeAt(params, 882L, fire));
            quartz.executeAt(params, 871L, fire);
            now = now.plusSeconds(5);
            quartz.executeAt(params, 871L, fire);
            quartz.executeAt(params, 871L, fire.plusSeconds(1));
            assertTrue(TenantContextHolder.isIgnore());
            verifyNoInteractions(llm);
            worker.poll();
            assertTrue(TenantContextHolder.isIgnore());
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        var page = tasks.history(id, 1, 20).getData();
        assertEquals(2, page.getTotal());
        assertEquals("SKIPPED", page.getList().getFirst().state());
        var scheduled = page.getList().getLast();
        assertEquals(now.minusSeconds(5), scheduled.windowTime());
        assertEquals("SUCCEEDED", scheduled.state(), scheduled.message());
        assertEquals("SCHEDULED", runs.selectById(scheduled.runId()).getTriggerType());
        assertEquals(0L, runs.selectById(scheduled.runId()).getUserId());
    }

    @Test
    void stoppedSchedulesDropQueuedCronWithoutDiscardingManualWork() {
        jobs.schedule(id, TENANT, 871L, now);
        assertThrows(BusinessException.class, () -> configs.updateJob(id, new AiAgentJob()));
        assertThrows(BusinessException.class, () -> configs.deleteJob(id));
        configs.changeStatus(id, 0);
        assertEquals("CANCELLED", latest().state());
        jobs.schedule(id, TENANT, 871L, now.plusMinutes(1));
        assertEquals(1, tasks.history(id, 1, 20).getData().getTotal());
        now = now.plusSeconds(2);
        var manual = tasks.submit(id).getData();
        configs.changeStatus(id, 0);
        assertEquals("QUEUED", latest().state());
        tasks.cancel(id, manual);
        verifyNoInteractions(llm);
    }

    @Test
    void revokedOperatorCannotStartAndFailedWindowHasOneSuccessor() {
        var first = tasks.submit(id).getData();
        when(users.getById(REQUESTER)).thenReturn(null);
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertNull(latest().runId());
        assertTrue(latest().retryable());
        verifyNoInteractions(llm);
        var retry = tasks.retry(id, first).getData();
        assertEquals(retry, tasks.retry(id, first).getData());
        assertEquals(2, latest().attemptNo());
        assertEquals("RETRY", latest().triggerType());
        assertFalse(tasks.history(id, 2, 1).getData().getList().getFirst().retryable());
        assertThrows(BusinessException.class, () -> tasks.retry(id, retry));
        assertEquals(2, tasks.history(id, 1, 20).getData().getTotal());
    }

    @Test
    void failedOrStaleAccessNeverCrossesTenantOrGrantBoundary() {
        var first = tasks.submit(id).getData();
        assertThrows(BusinessException.class, () -> tasks.submit(22));
        login(REQUESTER, TENANT, "ai:agent:query");
        assertThrows(AccessDeniedException.class, () -> tasks.cancel(id, first));
        assertThrows(AccessDeniedException.class, () -> tasks.submit(id));
        login(72, 8, "ai:agent:query", "ai:agent:job:run");
        assertThrows(BusinessException.class, () -> tasks.history(id, 1, 20));
        assertThrows(BusinessException.class, () -> tasks.cancel(22, first));
        assertThrows(BusinessException.class, () -> tasks.retry(22, first));
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> tasks.history(22, 1, 20));
        verifyNoInteractions(llm);
    }

    @Test
    void saturatedWorkersCannotBlockExpiryOrRunModelsOnThePollingThread() {
        var execution = tasks.submit(id).getData();
        var botExecution = api.trial(id, new Version(1)).getData();
        var saturated = new ScheduleDispatcher(List.of(botSource, jobSource), task -> {
            throw new RejectedExecutionException();
        });
        saturated.poll();
        assertEquals("QUEUED", latest().state());
        // 即便扫描与加锁之间时钟偏移，收尾请求也绝不能变成普通领取。
        assertNull(jobs.claim(new Route(TENANT, id, execution, true)));
        assertNull(queue.claim(new Route(TENANT, id, botExecution, true)));
        assertEquals("QUEUED", executions.selectById(botExecution).getState());
        now = now.plusMinutes(3);
        saturated.poll();
        assertEquals("FAILED", latest().state());
        assertEquals("FAILED", executions.selectById(botExecution).getState());
        assertEquals("RELEASED", executions.selectById(botExecution).getBudgetState());
        assertNull(latest().runId());
        assertEquals(REQUESTER, UserContext.getCurrentUserId());
        verifyNoInteractions(llm);
    }

    @Test
    void localModelStillInFlightCannotOverrideItsTimeout() {
        tasks.submit(id);
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(call -> {
            calls.incrementAndGet();
            now = now.plusHours(1);
            // 原工作仍在本机登记，第二次扫描发现过期时须独立收尾。
            worker.poll();
            return response(Map.of("action", "final", "answer", "迟到回答"));
        });
        worker.poll();
        assertEquals(1, calls.get());
        assertEquals("FAILED", latest().state());
        assertEquals("FAILED", runs.selectById(latest().runId()).getStatus());
        assertNull(runs.selectById(latest().runId()).getFinalAnswer());
    }

    @Test
    void concurrentClaimsAndLateCompletionNeverReplay() throws Exception {
        var execution = tasks.submit(id).getData();
        var route = new Route(TENANT, id, execution);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var one = pool.submit(() -> { start.await(); return ScheduleDispatcher.isolated(TENANT, () -> jobs.claim(route)); });
            var two = pool.submit(() -> { start.await(); return ScheduleDispatcher.isolated(TENANT, () -> jobs.claim(route)); });
            start.countDown();
            assertTrue((one.get(10, TimeUnit.SECONDS) == null) != (two.get(10, TimeUnit.SECONDS) == null));
        }
        now = now.plusMinutes(3);
        worker.poll();
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertThrows(BusinessException.class, () -> jobs.started(route, 122, 120));
        assertNull(jobMapper.selectById(id).getLastRunId());
        verifyNoInteractions(llm);
    }

    @Test
    void editsSwitchTargetsWithoutChangingScheduleIdentity() {
        var change = new AiAgentJob();
        change.setAgentCode("");
        change.setTeamCode("team-a");
        change.setSysJobId(882L);
        change.setTenantId(8L);
        configs.updateJob(id, change);
        var team = jobMapper.selectById(id);
        assertEquals("", team.getAgentCode());
        assertEquals("team-a", team.getTeamCode());
        assertEquals(TENANT, team.getTenantId());
        assertEquals(871L, team.getSysJobId());
        change.setAgentCode("scheduled");
        assertThrows(BusinessException.class, () -> configs.updateJob(id, change));
        change.setTeamCode("");
        configs.updateJob(id, change);
        assertEquals("scheduled", jobMapper.selectById(id).getAgentCode());
        assertEquals("", jobMapper.selectById(id).getTeamCode());
    }

    @Test
    void invalidManualRequesterNeverFallsBackToScheduledPrivileges() {
        var execution = tasks.submit(id).getData();
        jdbc.update("UPDATE ai_agent_job_execution SET requester_id=0 WHERE id=?", execution);
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertNull(latest().runId());
        verifyNoInteractions(llm);
    }

    /** 真实图中断、待办事务、恢复队列与调度列表串联，模型和需审批的只读工具用合成数据。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void jobFollowsOriginalRunThroughApprovalWithoutReplayingIt(boolean approved) {
        var calls = new AtomicInteger();
        var tool = new AgentTool() {
            @Override
            public AgentToolDefinition definition() {
                return new AgentToolDefinition("approval_read", "核对记录", "test", AgentToolDefinition.Scope.CONVERSATION,
                        Effect.READ, true, "读取测试数据", AgentToolDefinition.objectSchema(Map.of()));
            }
            @Override
            public Object execute(Map<String, Object> args) {
                assertEquals(TENANT, TenantContextHolder.getTenantId());
                return "核验完成 " + calls.incrementAndGet();
            }
        };
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        var agents = session.getMapper(AiAgentConfigMapper.class);
        var graph = graph(agents, steps, new ToolRegistry(List.of(tool)));
        var scheduled = new JobWorker(jobs, access, time, session.getMapper(AiAgentJobExecutionMapper.class),
                agents, mock(AiAgentTeamService.class), graph, new AgentProperties());
        var approvals = new AgentApprovalQueue(session.getMapper(AiAgentApprovalResumeMapper.class),
                event -> {}, tx.getTransactionManager());
        var inbox = new AiAgentRunServiceImpl(runs, steps, todos, null, null, approvals, null, tenants, access);
        var notices = mock(NotificationService.class);
        var resumer = new AgentApprovalResumer(approvals, graph, new AgentRunEventBridge(notices, json),
                runs, notices, mock(AgentTaskActor.class), Runnable::run);
        when(llm.chatForDecision(any(), any(), any(), any())).thenReturn(
                response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "approval_read", "args", Map.of())))),
                response(Map.of("action", "final", "answer", "模拟巡检结果")));
        long execution = tasks.submit(id).getData();
        new ScheduleDispatcher(List.of(scheduled), Runnable::run).poll();
        var waiting = latest();
        assertEquals("WAITING_APPROVAL", waiting.state());
        assertEquals("PENDING", waiting.approvalStatus());
        assertTrue(waiting.runReadable());
        assertNull(waiting.finishTime());
        assertEquals(0, calls.get());
        var todo = todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, waiting.runId()));
        login(REQUESTER, TENANT, "ai:agent:approve", "ai:agent:reject", "ai:agent:query", "ai:agent:job:run");
        tx.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), approved, "内部办理意见"));
        assertEquals("RUNNING", latest().state());
        assertTrue(latest().approvalHandoff());
        assertNull(latest().finishTime());
        assertThrows(BusinessException.class, () -> tasks.cancel(id, execution));
        ScheduleDispatcher.isolated(TENANT, () -> {
            resumer.recover();
            resumer.recover();
            return null;
        });
        var finished = latest();
        assertEquals("SUCCEEDED", finished.state(), finished.message());
        assertEquals(approved ? 1 : 0, calls.get());
        assertEquals(approved ? "APPROVED" : "REJECTED", finished.approvalStatus());
        assertTrue(finished.message().contains(approved ? "运行已完成" : "被驳回的操作未执行"));
        assertEquals(execution, finished.id());
        assertEquals(waiting.runId(), finished.runId());
        assertEquals(runs.selectById(waiting.runId()).getEndTime(), finished.finishTime());
        assertNotNull(finished.finishTime());
        // 平台账号点击审批后的运行编号，仍从原任务读取详情与恢复后的步骤。
        UserContext.get().setAccountType(2);
        assertTrue(finished.runReadable());
        assertEquals(finished.runId(), details.getRun(finished.runId()).getData().getId());
        assertFalse(details.getSteps(finished.runId()).getData().isEmpty());
        assertFalse(json.writeValueAsString(finished).contains("内部办理意见"));
        assertFalse(json.writeValueAsString(finished).contains("模拟巡检结果"));
        assertEquals(1, tasks.history(id, 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> tasks.retry(id, execution));
    }

    /** 模拟升级前已移交的周期任务。后续审批、失败与清理均不回写调度终态或暴露原文。 */
    @Test
    void historicalHandoffsFollowLatestApprovalButNeverExposeUnrelatedRuns() {
        jobs.schedule(id, TENANT, 871L, now);
        long execution = latest().id();
        var route = new Route(TENANT, id, execution);
        jobs.claim(route);
        var run = new AiAgentRun();
        run.setUserId(0L);
        run.setTenantId(TENANT);
        run.setStatus("WAITING_APPROVAL");
        run.setTriggerType("SCHEDULED");
        runs.insert(run);
        jobs.started(route, run.getId(), 120);
        jobs.complete(route);
        jdbc.update("INSERT INTO ai_agent_todo(tenant_id,run_id,title,status) VALUES (7,?,'首次','APPROVED'),"
                + "(7,?,'再次','PENDING'),(8,?,'其他租户','REJECTED')", run.getId(), run.getId(), run.getId());
        assertEquals("PENDING", latest().approvalStatus());
        assertNull(latest().finishTime());
        jdbc.update("UPDATE ai_agent_todo SET status='APPROVED' WHERE tenant_id=7 AND run_id=?", run.getId());
        jdbc.update("UPDATE ai_agent_run SET status='FAILED',error_msg='内部异常',end_time=? WHERE id=?",
                now.plusMinutes(4), run.getId());
        assertEquals("FAILED", latest().state());
        assertEquals(now.plusMinutes(4), latest().finishTime());
        assertFalse(latest().retryable());
        assertFalse(json.writeValueAsString(latest()).contains("内部异常"));
        assertThrows(BusinessException.class, () -> tasks.retry(id, execution));
        assertEquals("WAITING_APPROVAL", jdbc.queryForObject("SELECT state FROM ai_agent_job_execution WHERE id=?",
                String.class, execution));
        jdbc.update("UPDATE ai_agent_run SET tenant_id=8 WHERE id=?", run.getId());
        assertNull(latest().runId());
        assertNull(latest().approvalStatus());
        assertNull(latest().finishTime());
        jdbc.update("UPDATE ai_agent_run SET tenant_id=7,user_id=71 WHERE id=?", run.getId());
        assertNull(latest().runId());
        jdbc.update("UPDATE ai_agent_run SET user_id=0,deleted=1 WHERE id=?", run.getId());
        assertNull(latest().runId());
        assertTrue(latest().message().contains("不可用"));
        verifyNoInteractions(llm);
    }

    @Test
    void resumedApprovalStaysOutOfCancellationTimeoutAndRetry() {
        var execution = tasks.submit(id).getData();
        var route = new Route(TENANT, id, execution);
        jobs.claim(route);
        var run = new AiAgentRun();
        run.setUserId(0L);
        run.setTenantId(TENANT);
        run.setStatus("RUNNING");
        run.setTriggerType("MANUAL");
        runs.insert(run);
        jobs.started(route, run.getId(), 120);
        // 模拟调度器在移交后掉线，审批已经办理，运行恢复为 RUNNING。
        jdbc.update("INSERT INTO ai_agent_todo(tenant_id, run_id, title, status) VALUES (?, ?, '审批', 'APPROVED')",
                TENANT, run.getId());
        assertThrows(BusinessException.class, () -> tasks.cancel(id, execution));
        now = now.plusMinutes(5);
        worker.poll();
        assertEquals("RUNNING", latest().state());
        assertTrue(latest().approvalHandoff());
        assertNull(latest().finishTime());
        assertEquals("RUNNING", runs.selectById(run.getId()).getStatus());
        assertThrows(BusinessException.class, () -> tasks.retry(id, execution));
        verifyNoInteractions(llm);
    }

    @Test
    void approvalWinsTheRaceAndCannotBeCancelledOrRetried() {
        var execution = tasks.submit(id).getData();
        var route = new Route(TENANT, id, execution);
        jobs.claim(route);
        var run = new AiAgentRun();
        run.setUserId(0L);
        run.setTenantId(TENANT);
        run.setStatus("RUNNING");
        run.setTriggerType("MANUAL");
        runs.insert(run);
        jobs.started(route, run.getId(), 120);
        jdbc.update("UPDATE ai_agent_run SET status='WAITING_APPROVAL' WHERE id=?", run.getId());
        assertThrows(BusinessException.class, () -> tasks.cancel(id, execution));
        now = now.plusMinutes(5);
        worker.poll();
        assertEquals("WAITING_APPROVAL", latest().state());
        assertFalse(latest().retryable());
        assertThrows(BusinessException.class, () -> tasks.retry(id, execution));
        assertEquals("WAITING_APPROVAL", runs.selectById(run.getId()).getStatus());
        assertNull(latest().finishTime());
        assertTrue(latest().approvalHandoff());
    }

    @Test
    void cancelDuringDecisionPreventsFurtherModelCallsAndLateSuccess() {
        long execution = tasks.submit(id).getData();
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(call -> {
            calls.incrementAndGet();
            // 模拟并发 HTTP 取消，不能把该身份带回执行线程。
            ScheduleDispatcher.isolated(TENANT, () -> {
                login(REQUESTER, TENANT, "ai:agent:query", "ai:agent:job:run");
                tasks.cancel(id, execution);
                return null;
            });
            return response("错误格式");
        });
        worker.poll();
        assertEquals(1, calls.get());
        assertEquals("CANCELLED", latest().state());
        assertEquals("CANCELLED", runs.selectById(latest().runId()).getStatus());
        assertNull(runs.selectById(latest().runId()).getFinalAnswer());
        assertTrue(SecurityContextHolder.getContext().getAuthentication().isAuthenticated());
    }
}
