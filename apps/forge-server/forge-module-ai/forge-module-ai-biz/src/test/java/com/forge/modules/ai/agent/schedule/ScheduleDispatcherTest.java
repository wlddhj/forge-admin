package com.forge.modules.ai.agent.schedule;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 反压、同号来源、线程身份恢复和切换先后顺序。 */
class ScheduleDispatcherTest {
    @Test
    void saturationAndDuplicatePollNeverClaimBeforeTheWorkerStarts() {
        var busy = new AtomicBoolean(true);
        var events = new ArrayList<String>();
        var tasks = new ArrayList<Runnable>();
        var dispatcher = new ScheduleDispatcher(List.of(source("bot", events), source("job", events)), task -> {
            if (busy.get()) throw new RejectedExecutionException();
            tasks.add(task);
        });
        dispatcher.poll();
        assertTrue(tasks.isEmpty());
        busy.set(false);
        dispatcher.poll();
        dispatcher.poll();
        assertTrue(events.isEmpty());
        assertEquals(4, tasks.size());
        var previous = new UserContext();
        UserContext.set(previous);
        TenantContextHolder.setTenantId(8L);
        TenantContextHolder.setIgnore(true);
        var security = SecurityContextHolder.getContext();
        try {
            tasks.forEach(Runnable::run);
            assertEquals(List.of("job1", "bot1", "job2", "bot2"), events);
            assertSame(previous, UserContext.get());
            assertSame(security, SecurityContextHolder.getContext());
            assertTrue(TenantContextHolder.isIgnore());
            assertEquals(8L, TenantContextHolder.getTenantId());
        } finally {
            UserContext.clear();
            TenantContextHolder.clear();
            SecurityContextHolder.clearContext();
        }
    }

    private static ScheduleSource source(String name, List<String> events) {
        return new ScheduleSource() {
            @Override public List<Route> pending() { return List.of(new Route(7, 1, 1), new Route(7, 2, 2)); }
            @Override public void process(Route route) {
                assertEquals(7L, TenantContextHolder.getTenantId());
                assertFalse(TenantContextHolder.isIgnore());
                assertNull(UserContext.get());
                events.add(name + route.executionId());
                if (route.executionId() == 1) throw new IllegalStateException("模拟执行异常");
            }
        };
    }
}
