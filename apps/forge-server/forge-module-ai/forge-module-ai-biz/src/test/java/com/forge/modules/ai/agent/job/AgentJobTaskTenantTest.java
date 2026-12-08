package com.forge.modules.ai.agent.job;

import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.ai.service.AiAgentTeamService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证 Quartz 全局上下文中的同名团队按任务租户解析与执行。 */
class AgentJobTaskTenantTest {

    @Test
    void 同名团队分别在各自租户运行并还原Quartz上下文() {
        var jobs = mock(AiAgentJobMapper.class);
        var teams = mock(AiAgentTeamService.class);
        var runner = mock(AgentGraphRunner.class);
        var task = new AgentJobTask(jobs, mock(AiAgentConfigMapper.class), teams, runner);
        for (long tenant : List.of(17L, 28L)) {
            var job = new AiAgentJob();
            job.setId(tenant);
            job.setTenantId(tenant);
            job.setTeamCode("same-team");
            when(jobs.selectById(tenant)).thenReturn(job);
        }
        when(teams.getEnabledByCode("same-team")).thenAnswer(invocation -> {
            assertFalse(TenantContextHolder.isIgnore());
            var team = new AiAgentTeam();
            team.setId(TenantContextHolder.getTenantId());
            return team;
        });
        when(runner.runTeamStream(any(), any(), any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            assertFalse(TenantContextHolder.isIgnore());
            AiAgentTeam team = invocation.getArgument(0);
            assertEquals(team.getId(), TenantContextHolder.getTenantId());
            var result = new AiAgentRun();
            result.setId(team.getId());
            return result;
        });
        try {
            TenantContextHolder.setIgnore(true);
            for (long tenant : List.of(17L, 28L)) {
                task.execute(Map.of("agentJobId", tenant));
                assertTrue(TenantContextHolder.isIgnore());
                assertEquals(tenant, jobs.selectById(tenant).getLastRunId());
            }
        } finally {
            TenantContextHolder.clear();
        }
    }
}
