package com.forge.integration;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.api.agent.McpBotTemplate.Item;
import com.forge.modules.ai.api.agent.McpBotTemplate.Snapshot;
import com.forge.modules.ai.cost.CostAttribution;
import com.forge.modules.ai.dto.cost.Cost;
import com.forge.modules.ai.entity.AiCostCall;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Switch;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import com.forge.modules.ai.dto.agent.BotReportDtos.Rule;
import com.forge.modules.ai.dto.agent.BotReportDtos.Submit;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.system.dto.user.CachedUserAuth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 使用生产调度、岗位持久化、业务编排和权限恢复。外部查询边界与模型返回固定样本，不访问真实服务。 */
class BotGitHubIntegrationTest extends ScheduleTestSupport {
    private static final Snapshot SAMPLE = new Snapshot("example/project", List.of(
            new Item("list_issues", "#110", "不可信标题"),
            new Item("list_pull_requests", null, ""),
            new Item("list_commits", "a".repeat(40), "外部提交说明")));

    @BeforeEach
    void project() {
        var permissions = new ArrayList<>(PERMISSIONS);
        permissions.remove("workflow:instance:list");
        permissions.addAll(List.of("ai:bot:identity", "ai:mcp:query", "ai:mcp:manage", "ai:mcp:debug"));
        login(REQUESTER, TENANT, permissions.toArray(String[]::new));
        when(auth.loadFresh(any())).thenReturn(CachedUserAuth.builder().userId(REQUESTER).tenantId(TENANT)
                .username("巡检人").accountType(1).permissionCodes(permissions).build());
        assertTrue(api.templates().getData().stream().anyMatch(t -> GitHubProjectAgent.CODE.equals(t.code())));
        id = api.create(projectSettings(0, 3)).getData();
    }

    private Settings projectSettings(int revision, int identityRevision) {
        return new Settings("项目巡检", GitHubProjectAgent.CODE, "09:00", 1, null, null, 3, revision, 99L, identityRevision);
    }

    private Execution latest() {
        return api.history(id, 1, 20).getData().getList().getFirst();
    }

    private void answer(int hits, String next) {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            ChatRequest request = call.getArgument(0);
            assertFalse(request.getContent().contains("不可信标题"));
            assertFalse(request.getContent().contains("外部提交说明"));
            assertFalse(request.getContent().contains("example/project"));
            assertTrue(request.getContent().contains("PR为空"));
            return response(Map.of("hits", hits, "next", next));
        });
    }

    @Test
    void scheduledSnapshotIsBoundBeforeModelAndPrivateAfterCompletion() {
        when(github.patrol(any(), any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            inv.getArgument(1, Runnable.class).run();
            return SAMPLE;
        });
        answer(2, "CHECK_COMMIT");
        api.toggle(id, new Switch(1, true));
        now = now.plusMinutes(1);
        worker.poll();
        worker.poll();
        var event = latest();
        assertEquals("SUCCEEDED", event.state(), event.message());
        assertEquals("SCHEDULE", event.triggerType());
        assertEquals("USED", event.budgetState());
        assertEquals(99L, event.identityId());
        assertEquals(3, event.identityRevision());
        assertEquals(1, api.history(id, 1, 20).getData().getTotal());
        var run = runs.selectById(event.runId());
        assertEquals(REQUESTER, run.getUserId());
        // 从已落库的模型运行追溯岗位和尝试，不接受调用方自行指定费用归属。
        var cost = new AiCostCall();
        cost.setTenantId(TENANT);
        new CostAttribution(runs, executions, null, json).apply(cost,
                new Cost.Origin(TENANT, null, "AGENT", null, event.runId(), null, null, List.of()));
        assertEquals("BOT", cost.getSource());
        assertEquals(id, cost.getBotId());
        assertEquals(event.id(), cost.getExecutionId());
        assertEquals(1, cost.getAttemptNo());
        assertFalse(run.getFinalAnswer().contains("不可信标题"));
        var note = api.draft(id, event.id()).getData();
        assertTrue(note.contains("example/project") && note.contains("#110") && note.contains("暂无记录"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot_report", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_todo", Integer.class));
        verify(github).patrol(any(), any());
        api.toggle(id, new Switch(2, false));
        api.update(id, projectSettings(3, 4));
        assertFalse(access.canUse(id, event.id()));
        assertThrows(BusinessException.class, () -> api.draft(id, event.id()));
    }

    @Test
    void insufficientBudgetSkipsModelAndRetryStaysInOriginalWindow() {
        when(github.patrol(any(), any())).thenThrow(new BusinessException(429, "限额")).thenReturn(SAMPLE);
        long first = api.trial(id, new Version(1)).getData();
        worker.poll();
        var failed = latest();
        assertEquals("FAILED", failed.state());
        assertEquals("RELEASED", failed.budgetState());
        assertNull(failed.runId());
        verifyNoInteractions(llm);
        answer(2, "CHECK_ISSUE");
        now = now.plusMinutes(4);
        long retry = api.retry(id, first, new Version(1)).getData();
        assertEquals(retry, api.retry(id, first, new Version(1)).getData());
        worker.poll();
        assertEquals("SUCCEEDED", latest().state(), latest().message());
        assertEquals(2, latest().attemptNo());
        assertEquals(failed.windowTime(), latest().windowTime());
        verify(github, times(2)).patrol(any(), any());
    }

    @Test
    void expiredSamplingReleasesReservationAndKeepsFutureWindowsEnabled() {
        api.toggle(id, new Switch(1, true));
        when(github.patrol(any(), any())).thenThrow(new BusinessException(408, "本轮已跨日"));
        now = now.plusMinutes(1);
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertEquals("RELEASED", latest().budgetState());
        assertEquals("ACTIVE", api.list("项目", "", 1, 20).getData().getList().getFirst().state());
        verifyNoInteractions(llm);
    }

    @Test
    void revokedIdentityAfterAdmissionStopsBeforeModelAndPausesSchedule() {
        api.toggle(id, new Switch(1, true));
        when(github.patrol(any(), any())).thenAnswer(inv -> {
            doThrow(new BusinessException(403, "授权已撤销")).when(serviceIdentities).checkAssignment(99L, 3, Set.of("list_issues", "list_pull_requests", "list_commits"));
            return SAMPLE;
        });
        now = now.plusMinutes(1);
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertEquals("PAUSED", api.list("项目", "", 1, 20).getData().getList().getFirst().state());
        verifyNoInteractions(llm);
        assertThrows(BusinessException.class, () -> api.trial(id, new Version(3)));
    }

    @Test
    void cancellationDuringSamplingAndMismatchedConclusionNeverPublish() {
        long execution = api.trial(id, new Version(1)).getData();
        when(github.patrol(any(), any())).thenAnswer(inv -> {
            // 调度工作线程没有登录身份，取消来自另一条已登录的请求。
            try (var pool = Executors.newSingleThreadExecutor()) {
                pool.submit(() -> {
                    login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new));
                    api.cancel(id, execution);
                }).get(5, TimeUnit.SECONDS);
            }
            return SAMPLE;
        }).thenReturn(SAMPLE);
        worker.poll();
        assertEquals("CANCELLED", latest().state());
        verifyNoInteractions(llm);
        now = now.plusMinutes(2);
        answer(2, "CHECK_PR");
        var second = api.trial(id, new Version(1)).getData();
        worker.poll();
        assertEquals("FAILED", latest().state());
        assertEquals("USED", latest().budgetState());
        assertThrows(BusinessException.class, () -> api.draft(id, second));
        api.update(id, projectSettings(1, 4));
        assertThrows(BusinessException.class, () -> api.retry(id, second, new Version(2)));
    }

    @Test
    void serviceTemplateCannotExposeReportsEvenWithAllReportPermissions() {
        var template = api.templates().getData().stream().filter(t -> GitHubProjectAgent.CODE.equals(t.code()))
                .findFirst().orElseThrow();
        assertTrue(template.capabilities().serviceIdentity());
        assertFalse(template.capabilities().reportable());
        assertEquals(Set.of("list_issues", "list_pull_requests", "list_commits"), template.supportedTools());
        assertThrows(BusinessException.class, () -> reportApi.rule(id));
        assertThrows(BusinessException.class, () -> reportApi.candidates(id));
        assertThrows(BusinessException.class, () -> reportApi.configure(id, new Rule(1, true, 72L, 73L, null, null)));
        assertEquals(403, assertThrows(BusinessException.class, () -> reportApi.submit(id, 1, new Submit(72L, 73L))).getCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot_report", Integer.class));
        verifyNoInteractions(llm, github);
    }

    @Test
    void workflowCannotBindAndOrdinaryEditorCannotCreateProject() {
        assertThrows(BusinessException.class, () -> api.create(new Settings("混用", CODE, "10:00", 1,
                null, null, 1, 0, 99L, 3)));
        login(REQUESTER, TENANT, PERMISSIONS.toArray(String[]::new));
        assertFalse(api.templates().getData().stream().anyMatch(t -> GitHubProjectAgent.CODE.equals(t.code())));
        assertThrows(BusinessException.class, () -> api.create(projectSettings(0, 3)));
    }
}
