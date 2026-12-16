package com.forge.modules.ai.agent.job;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentJobExecution;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.service.AiAgentTeamService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证 Quartz 全局上下文中的同名团队按任务租户解析与执行。 */
class AgentJobTaskTenantTest {

    @Test
    void 同名团队分别在各自租户运行并还原Quartz上下文() {
        var queue = mock(JobExecutionQueue.class);
        var clock = new ScheduleClock();
        var records = mock(AiAgentJobExecutionMapper.class);
        var teams = mock(AiAgentTeamService.class);
        var runner = mock(AgentGraphRunner.class);
        var source = new JobWorker(queue, mock(JobAccess.class), clock, records, mock(AiAgentConfigMapper.class),
                teams, runner, new AgentProperties());
        var dispatcher = new ScheduleDispatcher(List.of(source), Runnable::run);
        var routes = new ArrayList<AiAgentJobExecution>();
        var completed = new ArrayList<Long>();
        for (long tenant : List.of(17L, 28L)) {
            var job = new AiAgentJob();
            job.setId(tenant);
            job.setTenantId(tenant);
            job.setTeamCode("same-team");
            job.setInputTemplate("团队巡检 {date} {yesterday} {datetime}");
            var row = new AiAgentJobExecution();
            row.setId(tenant);
            row.setJobId(tenant);
            row.setTenantId(tenant);
            row.setRequesterId(0L);
            row.setTriggerType("SCHEDULE");
            row.setDeadlineTime(clock.now().plusMinutes(2));
            routes.add(row);
            when(queue.claim(new Route(tenant, tenant, tenant))).thenReturn(new JobExecutionQueue.Claim(job, row));
        }
        when(records.pending(any())).thenReturn(routes);
        when(teams.getEnabledByCode("same-team")).thenAnswer(invocation -> {
            assertFalse(TenantContextHolder.isIgnore());
            var team = new AiAgentTeam();
            team.setId(TenantContextHolder.getTenantId());
            return team;
        });
        when(runner.runScheduled(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            assertFalse(TenantContextHolder.isIgnore());
            AiAgentTeam team = invocation.getArgument(1);
            assertEquals("SCHEDULED", invocation.getArgument(2));
            assertFalse(invocation.<String>getArgument(3).contains("{"));
            assertNull(UserContext.get());
            completed.add(team.getId());
            assertEquals(team.getId(), TenantContextHolder.getTenantId());
            var result = new AiAgentRun();
            result.setId(team.getId());
            return result;
        });
        try {
            TenantContextHolder.setIgnore(true);
            dispatcher.poll();
            assertTrue(TenantContextHolder.isIgnore());
            assertEquals(List.of(17L, 28L), completed);
        } finally {
            TenantContextHolder.clear();
        }
    }
}
