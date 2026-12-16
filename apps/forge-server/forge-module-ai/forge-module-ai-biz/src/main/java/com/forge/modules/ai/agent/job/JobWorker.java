package com.forge.modules.ai.agent.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.job.JobExecutionQueue.Claim;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.schedule.ScheduleSource;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.service.AiAgentTeamService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 通用任务来源。单 Agent 与团队始终以 userId 0 运行，保留原模板语法和审批策略。 */
@Component
@RequiredArgsConstructor
public class JobWorker implements ScheduleSource {
    private final JobExecutionQueue queue;
    private final JobAccess access;
    private final ScheduleClock clock;
    private final AiAgentJobExecutionMapper records;
    private final AiAgentConfigMapper configs;
    private final AiAgentTeamService teamService;
    private final AgentGraphRunner runner;
    private final AgentProperties properties;

    @Override
    public List<Route> pending() {
        var now = clock.now();
        return records.pending(now).stream()
                .map(row -> Route.candidate(row.getJobId(), row, now)).toList();
    }

    @Override
    public void process(Route route) {
        var claim = queue.claim(route);
        if (claim != null) run(claim);
    }

    /** 原同步接口复用领取与执行逻辑，调用方等待结果，避免在异步投递前丢失返回契约。 */
    public AiAgentRun immediate(long id) {
        var claim = queue.immediate(id);
        return ScheduleDispatcher.isolated(claim.job().getTenantId(), () -> run(claim));
    }

    private AiAgentRun run(Claim claim) {
        var job = claim.job();
        var route = claim.route();
        try {
            access.authorize(route.tenantId(), claim.row().getRequesterId(), claim.row().getTriggerType());
            queue.check(route);
            String input = renderTemplate(job.getInputTemplate());
            String trigger = ScheduleLifecycle.SCHEDULE.equals(claim.row().getTriggerType()) ? "SCHEDULED" : "MANUAL";
            if (job.getTeamCode() != null && !job.getTeamCode().isBlank()) {
                var team = teamService.getEnabledByCode(job.getTeamCode());
                teamService.loadEnabledMembers(team.getId());
                return runner.runScheduled(null, team, trigger, input, guard(route, null));
            }
            var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                    .eq(AiAgentConfig::getAgentCode, job.getAgentCode()).eq(AiAgentConfig::getStatus, 1)
                    .eq(AiAgentConfig::getExecutionMode, AiAgentConfig.MODE_LEGACY).last("LIMIT 1"));
            if (config == null) throw new BusinessException("Agent 不存在或未启用");
            return runner.runScheduled(config, null, trigger, input, guard(route, config.getTimeoutSeconds()));
        } finally {
            // 未关联运行表示启动前失败。运行已落库则按库内状态收尾，不发布原异常正文。
            queue.complete(route);
        }
    }

    private RunGuard guard(Route route, Integer seconds) {
        int timeout = seconds == null ? properties.getRunTimeoutSeconds() : seconds;
        return new RunGuard(id -> queue.started(route, id, timeout), () ->
                AgentApprovalQueue.withTenant(route.tenantId(), () -> {
                    queue.check(route);
                    return null;
                }));
    }

    /**
     * 占位符：{date} 当日、{yesterday} 昨日、{datetime} 当前时刻
     */
    String renderTemplate(String template) {
        if (template == null || template.isBlank()) {
            return "请执行例行任务。";
        }
        LocalDateTime current = LocalDateTime.now();
        LocalDate today = current.toLocalDate();
        return template
                .replace("{date}", today.format(DateTimeFormatter.ISO_LOCAL_DATE))
                .replace("{yesterday}", today.minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE))
                .replace("{datetime}", current.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
    }
}
