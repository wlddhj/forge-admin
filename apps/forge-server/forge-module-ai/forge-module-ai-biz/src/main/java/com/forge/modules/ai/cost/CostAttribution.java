package com.forge.modules.ai.cost;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.entity.AiAgentJobExecution;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.entity.AiCostCall;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashSet;
import java.util.Set;

/** 从实际运行及调度尝试还原费用归属。审批恢复仍使用原运行，不读取审批人或手动触发人。 */
@Component
@RequiredArgsConstructor
public class CostAttribution {
    private final AiAgentRunMapper runs;
    private final AiBotExecutionMapper bots;
    private final AiAgentJobExecutionMapper jobs;
    private final ObjectMapper json;

    /** 只保存固定版本标签。多技能共享一次调用，团队只标记当前角色实际加载的技能。 */
    public void apply(AiCostCall call, Origin origin) {
        call.setUserId(origin.userId() == null ? 0L : origin.userId());
        call.setSource(origin.source());
        call.setAgentId(origin.agentId());
        call.setRunId(origin.runId());
        call.setTaskId(origin.taskId());
        call.setBatchId(origin.batchId());
        var refs = new LinkedHashSet<>(origin.skills());
        if (origin.runId() != null) {
            var run = runs.selectOne(new LambdaQueryWrapper<AiAgentRun>()
                    .select(AiAgentRun::getAgentId, AiAgentRun::getTeamId, AiAgentRun::getUserId,
                            AiAgentRun::getParentTaskId, AiAgentRun::getExecutionProfile)
                    .eq(AiAgentRun::getTenantId, call.getTenantId()).eq(AiAgentRun::getId, origin.runId()));
            if (run == null) throw new BusinessException(403, "未找到当前租户的模型调用运行记录");
            call.setTaskId(run.getParentTaskId());
            call.setTeamId(run.getTeamId());
            if (run.getTeamId() == null) call.setAgentId(run.getAgentId());
            call.setUserId(run.getUserId() == null ? 0L : run.getUserId());
            if (run.getExecutionProfile() != null && !run.getExecutionProfile().isBlank()) {
                var profile = json.readTree(run.getExecutionProfile());
                addRefs(refs, profile);
                for (var member : profile.path("teamSkills")) {
                    if (member.path("agentId").asLong(-1) == (call.getAgentId() == null ? 0L : call.getAgentId())) {
                        addRefs(refs, member);
                    }
                }
            }
            schedule(call);
        }
        if (!refs.isEmpty()) call.setSkillRefs("|" + String.join("|", refs) + "|");
    }

    private void addRefs(Set<String> refs, JsonNode profile) {
        for (var skill : profile.path("skills")) {
            String ref = skill.path("ref").asString("");
            if (!ref.isBlank() && !ref.contains("|")) refs.add(ref);
        }
    }

    private void schedule(AiCostCall call) {
        var bot = bots.selectOne(new LambdaQueryWrapper<AiBotExecution>()
                .select(AiBotExecution::getId, AiBotExecution::getBotId, AiBotExecution::getOwnerId, AiBotExecution::getAttemptNo)
                .eq(AiBotExecution::getTenantId, call.getTenantId()).eq(AiBotExecution::getRunId, call.getRunId()));
        if (bot != null) {
            call.setSource("BOT");
            call.setUserId(bot.getOwnerId());
            call.setBotId(bot.getBotId());
            call.setExecutionId(bot.getId());
            call.setAttemptNo(bot.getAttemptNo());
            return;
        }
        var job = jobs.selectOne(new LambdaQueryWrapper<AiAgentJobExecution>()
                .select(AiAgentJobExecution::getId, AiAgentJobExecution::getJobId, AiAgentJobExecution::getAttemptNo)
                .eq(AiAgentJobExecution::getTenantId, call.getTenantId()).eq(AiAgentJobExecution::getRunId, call.getRunId()));
        if (job != null) {
            call.setSource("JOB");
            call.setUserId(0L);
            call.setJobId(job.getJobId());
            call.setExecutionId(job.getId());
            call.setAttemptNo(job.getAttemptNo());
        }
    }
}
