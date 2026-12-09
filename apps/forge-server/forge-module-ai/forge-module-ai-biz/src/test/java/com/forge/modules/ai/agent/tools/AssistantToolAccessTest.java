package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.entity.AiAgentConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class AssistantToolAccessTest {
    private final ToolExecutionContext caller = ToolExecutionContext.of(12L, 7L);
    private final AtomicBoolean allowed = new AtomicBoolean(true);
    private final AgentTaskActor actor = mock(AgentTaskActor.class);
    private final AssistantReadTool workbench = new AssistantReadTool() {
        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.assistantLookup("test_mine", "个人事项", "test", "测试");
        }

        @Override
        public boolean allowed() {
            assertEquals(caller.userId(), UserContext.getCurrentUserId());
            assertEquals(caller.tenantId(), TenantContextHolder.getTenantId());
            return allowed.get();
        }

        @Override
        public AgentToolOutput read() {
            return new AgentToolOutput(Map.of("count", 1), null, "已查询");
        }
    };
    private final ToolRegistry tools = new ToolRegistry(List.of(workbench), null,
            new AssistantToolAccess(actor, new TenantProperties()));

    @AfterEach
    void clearContext() {
        TenantContextHolder.clear();
        UserContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void assistantOnlyAndRechecksPermissionWithVerifiedCaller() {
        TenantContextHolder.setTenantId(caller.tenantId());
        var previousUser = new UserContext();
        previousUser.setUserId(33L);
        UserContext.set(previousUser);
        var previousSecurity = SecurityContextHolder.getContext();
        var previousAuth = new TestingAuthenticationToken("previous", null, "test");
        previousSecurity.setAuthentication(previousAuth);
        restoreCaller("ai:agent:run");
        String code = workbench.name();

        assertFalse(tools.legacyRun(caller).isAllowed(code, null));
        assertThrows(BusinessException.class, () -> tools.execute(code, Map.of(), caller));
        var assistant = tools.assistantRun(caller);
        assertTrue(assistant.isAllowed(code, null));
        assertThrows(BusinessException.class, () -> assistant.execute(code, Map.of("userId", 33), caller));
        assertThrows(BusinessException.class,
                () -> assistant.execute(code, Map.of(), ToolExecutionContext.of(33L, 7L)));
        assertEquals(Map.of("count", 1), ((AgentToolOutput) assistant.execute(code, Map.of(), caller)).modelData());

        allowed.set(false);
        assertFalse(tools.assistantRun(caller).isAllowed(code, null));
        var denied = assertThrows(BusinessException.class, () -> assistant.execute(code, Map.of(), caller));
        assertEquals(403, denied.getCode());
        assertSame(previousSecurity, SecurityContextHolder.getContext());
        assertSame(previousAuth, SecurityContextHolder.getContext().getAuthentication());
        assertSame(previousUser, UserContext.get());
        assertEquals(caller.tenantId(), TenantContextHolder.getTenantId());
    }

    @Test
    void workerReadsAsCallerAndAuditReceivesOnlySummary() {
        TenantContextHolder.setTenantId(caller.tenantId());
        restoreCaller("ai:agent:run");
        var events = new ArrayList<AgentEvents.AgentEvent>();
        var assistant = tools.assistantRun(caller);
        var ctx = new AgentGraphContext(new AiAgentConfig(), Map.of(), assistant, events::add, new AtomicInteger());
        ctx.setUserId(caller.userId());
        ctx.setTenantId(caller.tenantId());
        try (var worker = Executors.newSingleThreadExecutor()) {
            var executor = new ToolParallelExecutor(worker, worker, JsonMapper.shared());
            var calls = List.of(Map.of("tool", workbench.name(), "args", Map.of()));
            var results = executor.runParallel(ctx, "tools", calls, ctx.toolContext(), null, null,
                    ctx::nextSeq, UnaryOperator.identity(), 1, new ToolParallelExecutor.Invocation("test", 1, null));
            assertEquals("{\"count\":1}", results.getFirst().get("result"));
            var resultEvent = events.stream().filter(e -> e.type() == AgentEvents.Type.TOOL_RESULT).findFirst().orElseThrow();
            assertEquals("已查询", resultEvent.payload().get("output"));
        }
    }

    @Test
    void refusesMissingWrongOrBypassedTenant() {
        assertFalse(tools.assistantRun(caller).isAllowed(workbench.name(), null));
        TenantContextHolder.setTenantId(8L);
        assertFalse(tools.assistantRun(caller).isAllowed(workbench.name(), null));
        TenantContextHolder.setTenantId(caller.tenantId());
        TenantContextHolder.setIgnore(true);
        assertFalse(tools.assistantRun(caller).isAllowed(workbench.name(), null));
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    void hidesToolsWhenAssistantPermissionIsRevoked() {
        TenantContextHolder.setTenantId(caller.tenantId());
        restoreCaller("ai:agent:run");
        var assistant = tools.assistantRun(caller);
        assertTrue(assistant.isAllowed(workbench.name(), null));

        restoreCaller("ai:agent:query");
        assertFalse(tools.assistantRun(caller).isAllowed(workbench.name(), null));
        var denied = assertThrows(BusinessException.class,
                () -> assistant.execute(workbench.name(), Map.of(), caller));
        assertEquals(403, denied.getCode());
    }

    private void restoreCaller(String permission) {
        doAnswer(call -> {
            var user = new UserContext();
            user.setUserId(caller.userId());
            UserContext.set(user);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("caller", null, permission));
            return null;
        }).when(actor).restore(caller.userId(), caller.tenantId());
    }
}
