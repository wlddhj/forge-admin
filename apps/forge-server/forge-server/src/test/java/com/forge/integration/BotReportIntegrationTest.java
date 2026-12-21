package com.forge.integration;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Switch;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import com.forge.modules.ai.dto.agent.BotReportDtos.Rule;
import com.forge.modules.ai.dto.agent.BotReportDtos.Submit;
import com.forge.modules.ai.dto.agent.BotReportDtos.Summary;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.dto.user.UserSimpleResponse;
import com.forge.modules.system.service.SysUserService.MemberPermissions;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogAgent;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** 使用真实巡检、租户 SQL、人工待办和本地命令事务验证站内投递，模型和权限目录使用替身。 */
class BotReportIntegrationTest extends ScheduleTestSupport {
    private static final long REVIEWER = 72L;
    private static final long RECIPIENT = 73L;
    private static final long ESCALATION = 74L;
    private static final String APPROVE = "ai:bot:approve";
    private static final String RECEIVE = "ai:bot:receive";
    private static final String WORKFLOW = "workflow:instance:list";
    private static final String QUERY = "ai:bot:query";
    private static final Submit SUBMIT = new Submit(REVIEWER, RECIPIENT);

    private static final String SCOPED = "test-scoped-backlog";
    private static final String READ = "test:scoped:read";

    /** 只通过业务 Agent 目录增加第三个岗位。复用统计工具，但要求单独的汇报阅读权限。 */
    @Override
    List<AgentDefinition<?, ?>> extraTemplates(WorkflowBacklogTool backlog) {
        return List.of(new WorkflowBacklogAgent(backlog) {
            @Override public Spec spec() {
                var base = super.spec();
                return new Spec(SCOPED, "专项巡检", "bot.test.scoped", base.resourceType(), base.prompt(),
                        base.tools(), base.maxSteps(), base.toolsPerStep(), base.timeoutSeconds());
            }
            @Override public Report report() { return new Report(READ, "专项阅读", null); }
        });
    }

    @BeforeEach
    void directory() {
        member(REVIEWER, QUERY, APPROVE, WORKFLOW);
        member(RECIPIENT, QUERY, RECEIVE, WORKFLOW);
        member(ESCALATION, QUERY, RECEIVE, WORKFLOW);
        when(users.getAllUsersSimple()).thenReturn(List.of(person(REVIEWER), person(RECIPIENT), person(ESCALATION)));
        jdbc.update("INSERT INTO flw_process VALUES (1,7,'buy','采购审批')");
        jdbc.update("INSERT INTO flw_instance VALUES (11,7,1,?)", LocalDateTime.now().minusHours(1));
        decisions(1, "CHECK_OLDEST");
    }

    private UserSimpleResponse person(long id) {
        var person = new UserSimpleResponse();
        person.setId(id);
        return person;
    }

    private void member(long id, String... codes) {
        var account = user(id);
        when(users.getById(id)).thenReturn(account);
        when(auth.loadFresh(account)).thenReturn(CachedUserAuth.builder().userId(id).tenantId(TENANT)
                .username("成员" + id).nickname("成员" + id).accountType(0).permissionCodes(List.of(codes)).build());
    }

    private void owner() { login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new)); }

    private long draft() {
        var execution = api.trial(id, new Version(1)).getData();
        worker.poll();
        assertTrue(api.draft(id, execution).getData().contains("采购审批"));
        return execution;
    }

    private Summary last() {
        owner();
        return reportApi.outbox(1, 20).getData().getList().getFirst();
    }

    private AiAgentTodo todo() {
        login(REVIEWER, TENANT, QUERY, APPROVE, WORKFLOW);
        var list = (List<?>) reportTodos.pageTodos("PENDING", 1, 20, true).get("records");
        assertEquals(1, list.size());
        return (AiAgentTodo) list.getFirst();
    }

    private void scheduled(int threshold) {
        reportApi.configure(id, new Rule(1, true, REVIEWER, RECIPIENT, threshold, ESCALATION));
        api.toggle(id, new Switch(2, true));
        now = now.plusMinutes(1);
        worker.poll();
    }

    @Test
    void newTemplateUsesItsOwnCommandAndFiltersInboxBeforePagination() {
        var item = api.templates().getData().stream().filter(t -> SCOPED.equals(t.code())).findFirst().orElseThrow();
        assertTrue(item.capabilities().reportable());
        assertFalse(item.capabilities().serviceIdentity());
        assertNull(item.capabilities().metricLabel());
        assertEquals("专项阅读", item.capabilities().permissionLabel());
        id = api.create(new Settings("专项", SCOPED, "09:00", 1, null, null, 2, 0, null, null)).getData();
        assertEquals(item.capabilities(), api.list("专项", "", 1, 20).getData().getList().getFirst().capabilities());
        var invalidRule = new Rule(1, true, REVIEWER, RECIPIENT, 1, ESCALATION);
        assertEquals(400, assertThrows(BusinessException.class, () -> reportApi.configure(id, invalidRule)).getCode());
        var execution = draft();
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, SUBMIT));
        member(REVIEWER, QUERY, APPROVE, WORKFLOW, READ);
        member(RECIPIENT, QUERY, RECEIVE, WORKFLOW, READ);
        var report = reportApi.submit(id, execution, SUBMIT).getData();
        var pending = todo();
        assertEquals(SCOPED, session.getMapper(AiAgentOperationMapper.class).selectById(pending.getRunId()).getAgentCode());
        reportTodos.handleTodo(pending.getId(), true, "确认");
        reportCommands.recover();
        assertEquals("DONE", last().state());
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW, READ);
        assertEquals(1L, reportApi.inbox(1, 1).getData().getTotal());
        assertTrue(reportApi.received(report).getData().contains("采购审批"));
        // 保留普通流程授权，但撤回专项授权，列表总数和直接按编号读取都必须受限。
        member(RECIPIENT, QUERY, RECEIVE, WORKFLOW);
        assertEquals(0L, reportApi.inbox(1, 1).getData().getTotal());
        assertThrows(BusinessException.class, () -> reportApi.received(report));
    }

    @Test
    void changedTemplateCannotReuseAnExistingApproval() {
        reportApi.submit(id, draft(), SUBMIT);
        var pending = todo();
        jdbc.update("UPDATE ai_agent_operation SET agent_code=? WHERE run_id=?", SCOPED, pending.getRunId());
        assertThrows(BusinessException.class, () -> reportApi.review(pending.getRunId()));
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        assertNull(last().deliveredTime());
    }

    @Test
    void candidateListsSeparateReviewAndReceiptAndRequireTheActualOwner() {
        when(users.visibleMemberPermissions(Set.of(QUERY, APPROVE, RECEIVE, WORKFLOW))).thenReturn(List.of(
                new MemberPermissions(REQUESTER, "本人", Set.of(QUERY, WORKFLOW, APPROVE, RECEIVE)),
                new MemberPermissions(REVIEWER, "审批", Set.of(QUERY, WORKFLOW, APPROVE)),
                new MemberPermissions(RECIPIENT, "接收", Set.of(QUERY, WORKFLOW, RECEIVE)),
                new MemberPermissions(ESCALATION, "无流程权限", Set.of(QUERY, APPROVE, RECEIVE)),
                new MemberPermissions(75L, "无巡检权限", Set.of(WORKFLOW, APPROVE, RECEIVE))));
        var choices = reportApi.candidates(id).getData();
        assertEquals(1, choices.reviewers().size());
        assertEquals(REVIEWER, choices.reviewers().getFirst().id());
        assertEquals(List.of(REQUESTER, RECIPIENT), choices.recipients().stream().map(item -> item.id()).toList());
        login(REQUESTER, TENANT, QUERY, "ai:agent:run", "ai:bot:run");
        assertThrows(AccessDeniedException.class, () -> reportApi.candidates(id));
        login(RECIPIENT, TENANT, PERMISSIONS.toArray(String[]::new));
        assertEquals(404, assertThrows(BusinessException.class, () -> reportApi.candidates(id)).getCode());
        login(REQUESTER, 8L, PERMISSIONS.toArray(String[]::new));
        assertEquals(404, assertThrows(BusinessException.class, () -> reportApi.candidates(id)).getCode());
    }

    @Test
    void savingReportsTheSelectedMemberAndEveryMissingPermissionAfterRevocation() {
        var rule = new Rule(1, true, REVIEWER, RECIPIENT, 1, ESCALATION);
        member(REVIEWER, WORKFLOW);
        var missing = assertThrows(BusinessException.class, () -> reportApi.configure(id, rule));
        assertEquals(403, missing.getCode());
        assertEquals("审批人 成员72（#72）缺少 BOT 巡检、审批汇报权限", missing.getMessage());
        member(REVIEWER, QUERY, WORKFLOW, APPROVE);
        member(RECIPIENT, QUERY, WORKFLOW);
        assertTrue(assertThrows(BusinessException.class, () -> reportApi.configure(id, rule))
                .getMessage().contains("常规接收人 成员73（#73）缺少 接收汇报"));
        assertTrue(assertThrows(BusinessException.class, () -> reportApi.submit(id, draft(), SUBMIT))
                .getMessage().startsWith("接收人 成员73（#73）"));
        member(RECIPIENT, QUERY, WORKFLOW, RECEIVE);
        member(ESCALATION, QUERY, RECEIVE);
        assertTrue(assertThrows(BusinessException.class, () -> reportApi.configure(id, rule))
                .getMessage().contains("升级接收人 成员74（#74）缺少 流程实例查询"));
        assertFalse(reportApi.rule(id).getData().enabled());
        assertEquals(0L, todos.selectCount(null));
    }

    @Test
    void approvalIsSeparateFromOriginalAndOnlyConfirmedRecipientCanRead() {
        long execution = draft();
        long original = executions.selectById(execution).getRunId();
        long report = reportApi.submit(id, execution, SUBMIT).getData();
        assertEquals(report, reportApi.submit(id, execution, SUBMIT).getData());
        assertEquals("WAITING", last().state());
        assertEquals("SUCCEEDED", runs.selectById(original).getStatus());
        assertEquals(1L, reportApi.outbox(1, 20).getData().getTotal());
        var pending = todo();
        assertTrue(pending.getBotReport());
        assertFalse(pending.getContent().contains("采购审批"));
        String preview = reportApi.review(pending.getRunId()).getData();
        assertTrue(preview.contains("采购审批"));
        assertFalse(preview.contains("汇报草稿"));
        assertThrows(AccessDeniedException.class, () -> api.draft(id, execution));
        login(REVIEWER, TENANT, QUERY, APPROVE, WORKFLOW, "ai:bot:run", "ai:agent:run");
        assertEquals(404, assertThrows(BusinessException.class, () -> api.draft(id, execution)).getCode());
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW, "ai:agent:approve");
        assertEquals(0L, reportApi.inbox(1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> reportApi.received(report));
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        todo();
        reportTodos.handleTodo(pending.getId(), true, "同意");
        assertThrows(BusinessException.class, () -> reportApi.review(pending.getRunId()));
        assertEquals("READY", last().state());
        reportCommands.recover();
        assertEquals("DONE", last().state());
        assertNotNull(last().deliveredTime());
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW);
        assertEquals(1L, reportApi.inbox(1, 20).getData().getTotal());
        assertEquals(preview, reportApi.received(report).getData());
        assertEquals(RECIPIENT, UserContext.getCurrentUserId());
        login(ESCALATION, TENANT, QUERY, RECEIVE, WORKFLOW);
        assertThrows(BusinessException.class, () -> reportApi.received(report));
        login(RECIPIENT, 8L, QUERY, RECEIVE, WORKFLOW);
        assertThrows(BusinessException.class, () -> reportApi.received(report));
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW);
        member(RECIPIENT, QUERY, RECEIVE);
        assertThrows(BusinessException.class, () -> reportApi.received(report));
        assertThrows(BusinessException.class, () -> reportApi.inbox(1, 20));
    }

    @Test
    void rejectedEventCannotBeResubmittedOrReroutedToAnotherReviewer() {
        long execution = draft();
        long report = reportApi.submit(id, execution, SUBMIT).getData();
        var pending = todo();
        reportTodos.handleTodo(pending.getId(), false, "不同意");
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        reportCommands.recover();
        assertEquals("REJECTED", last().state());
        assertNull(last().deliveredTime());
        assertEquals(report, reportApi.submit(id, execution, SUBMIT).getData());
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, new Submit(ESCALATION, RECIPIENT)));
        assertEquals(1L, todos.selectCount(null));
    }

    @Test
    void twoSchedulersShareTheEscalationEventAndCannotDuplicateDelivery() throws Exception {
        scheduled(1);
        assertEquals("NEW", last().state());
        var route = reports.pending().getFirst();
        // 模拟登记后进程退出，由两个节点同时按相同路由恢复。
        twice(() -> ScheduleDispatcher.isolated(TENANT, () -> { reports.process(route); return null; }));
        assertEquals(1L, todos.selectCount(null));
        assertEquals("ESCALATED", last().eventType());
        assertEquals(ESCALATION, last().recipientId());
        var pending = todo();
        reportTodos.handleTodo(pending.getId(), true, null);
        twice(reportCommands::recover);
        assertEquals("DONE", last().state());
        var delivered = last().deliveredTime();
        now = now.plusDays(1);
        reportCommands.recover();
        assertEquals(delivered, last().deliveredTime());
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW);
        assertEquals(0L, reportApi.inbox(1, 20).getData().getTotal());
        login(ESCALATION, TENANT, QUERY, RECEIVE, WORKFLOW);
        assertEquals(1L, reportApi.inbox(1, 20).getData().getTotal());
    }

    private void twice(Runnable action) throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var go = new CountDownLatch(1);
            var first = executor.submit(() -> { go.await(); action.run(); return true; });
            var second = executor.submit(() -> { go.await(); action.run(); return true; });
            go.countDown();
            assertTrue(first.get(8, TimeUnit.SECONDS));
            assertTrue(second.get(8, TimeUnit.SECONDS));
        }
    }

    @Test
    void scheduledSubmissionStopsOnRevocationAndPause() {
        scheduled(2);
        assertEquals("SCHEDULE", last().eventType());
        assertEquals(RECIPIENT, last().recipientId());
        member(RECIPIENT, QUERY, WORKFLOW);
        new ScheduleDispatcher(List.of(reports), Runnable::run).poll();
        assertEquals("BLOCKED", last().state());
        assertEquals(0L, todos.selectCount(null));
        member(RECIPIENT, QUERY, RECEIVE, WORKFLOW);
        now = now.plusHours(1);
        worker.poll();
        api.toggle(id, new Switch(3, false));
        new ScheduleDispatcher(List.of(reports), Runnable::run).poll();
        assertEquals("BLOCKED", last().state());
        assertEquals(2L, reportApi.outbox(1, 20).getData().getTotal());
        assertEquals(0L, todos.selectCount(null));
    }

    @Test
    void rollbackBetweenReceiptAndCommandCompletionLeavesOnlyTheApprovedCommand() {
        reportApi.submit(id, draft(), SUBMIT);
        var pending = todo();
        reportTodos.handleTodo(pending.getId(), true, null);
        // 模拟写入投递时间后、更新命令终态前进程中断，事务未提交。
        tx.executeWithoutResult(status -> {
            var op = session.getMapper(AiAgentOperationMapper.class).selectById(pending.getRunId());
            delivery.execute(op);
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(delivered_time) FROM ai_bot_report", Integer.class));
            status.setRollbackOnly();
        });
        assertEquals("READY", last().state());
        assertNull(last().deliveredTime());
        login(RECIPIENT, TENANT, QUERY, RECEIVE, WORKFLOW);
        assertEquals(0L, reportApi.inbox(1, 20).getData().getTotal());
        reportCommands.recover();
        reportCommands.recover();
        assertEquals(1L, reportApi.inbox(1, 20).getData().getTotal());
        assertEquals("DONE", last().state());
    }

    @Test
    void revokingRequesterBeforeReviewStillAllowsRejectionWithoutAccessToTheDraft() {
        reportApi.submit(id, draft(), SUBMIT);
        var pending = todo();
        member(REQUESTER, QUERY, WORKFLOW, "ai:bot:run", "ai:agent:run");
        assertThrows(BusinessException.class, () -> reportApi.review(pending.getRunId()));
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        reportTodos.handleTodo(pending.getId(), false, "授权失效");
        assertEquals("REJECTED", last().state());
        assertNull(last().deliveredTime());
    }

    @Test
    void recipientLosesAccessBetweenApprovalAndDispatch() {
        reportApi.submit(id, draft(), SUBMIT);
        var pending = todo();
        reportTodos.handleTodo(pending.getId(), true, null);
        member(RECIPIENT, QUERY, RECEIVE);
        reportCommands.recover();
        assertEquals("FAILED", last().state());
        member(RECIPIENT, QUERY, RECEIVE, WORKFLOW);
        reportCommands.recover();
        assertNull(last().deliveredTime());
        assertEquals(TENANT, TenantContextHolder.getTenantId());
    }

    @Test
    void alteredContentOrReviewerRevocationCannotPassApproval() {
        long execution = draft();
        reportApi.submit(id, execution, SUBMIT);
        var pending = todo();
        member(REVIEWER, QUERY, WORKFLOW);
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        assertThrows(BusinessException.class, () -> reportApi.review(pending.getRunId()));
        member(REVIEWER, QUERY, APPROVE, WORKFLOW);
        jdbc.update("UPDATE ai_bot_execution SET draft='被替换' WHERE id=?", execution);
        assertThrows(BusinessException.class, () -> reportApi.review(pending.getRunId()));
        assertThrows(BusinessException.class, () -> reportTodos.handleTodo(pending.getId(), true, null));
        assertEquals("WAITING", last().state());
        todo();
        reportTodos.handleTodo(pending.getId(), false, null);
        assertEquals("REJECTED", last().state());
    }

    @Test
    void rulesAreOptInVersionedAndTrialNeverAutoSubmits() {
        assertFalse(reportApi.rule(id).getData().enabled());
        var rule = new Rule(1, true, REVIEWER, RECIPIENT, 1, ESCALATION);
        assertThrows(BusinessException.class, () -> reportApi.configure(id, new Rule(1, true, REVIEWER, RECIPIENT, 1, null)));
        reportApi.configure(id, rule);
        assertThrows(BusinessException.class, () -> reportApi.configure(id, rule));
        assertEquals(2, reportApi.rule(id).getData().revision());
        api.trial(id, new Version(2));
        worker.poll();
        assertEquals(0L, reportApi.outbox(1, 20).getData().getTotal());
        reportApi.configure(id, new Rule(2, false, null, null, null, null));
        assertEquals(new Rule(3, false, null, null, null, null), reportApi.rule(id).getData());
    }

    @Test
    void scopeAndMemberChecksCannotBeBypassedBySubmittingAnId() {
        long execution = draft();
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, new Submit(REQUESTER, RECIPIENT)));
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, new Submit(RECIPIENT, RECIPIENT)));
        when(users.getAllUsersSimple()).thenReturn(List.of(person(REVIEWER)));
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, SUBMIT));
        when(users.getAllUsersSimple()).thenReturn(List.of(person(REVIEWER), person(RECIPIENT)));
        var foreign = user(RECIPIENT);
        foreign.setTenantId(8L);
        foreign.setAccountType(2);
        when(users.getById(RECIPIENT)).thenReturn(foreign);
        when(auth.loadFresh(foreign)).thenReturn(CachedUserAuth.builder().userId(RECIPIENT).tenantId(8L)
                .accountType(2).username("跨租户").permissionCodes(List.of(QUERY, RECEIVE, WORKFLOW)).build());
        assertThrows(BusinessException.class, () -> reportApi.submit(id, execution, SUBMIT));
        login(REQUESTER, TENANT, QUERY, "ai:agent:run", "ai:bot:run");
        assertThrows(AccessDeniedException.class, () -> reportApi.submit(id, execution, SUBMIT));
        owner();
        assertEquals(0L, todos.selectCount(null));
    }
}
