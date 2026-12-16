package com.forge.modules.ai.agent.job;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.system.job.JobHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/** 保留原 Quartz 任务名、参数和 Cron。回调只负责登记窗口，模型由统一调度器领取后执行。 */
@Component("agentJobTask")
@RequiredArgsConstructor
public class AgentJobTask implements JobHandler.Scheduled {
    private final JobAccess access;
    private final JobExecutionQueue queue;

    /** 兼容旧执行器的 Map 回调，使用当前秒作为窗口。 */
    @Override
    public void execute(Map<String, Object> params) {
        register(params, null, Instant.now());
    }

    /** Quartz 的计划时刻及系统任务编号来自调度上下文，忽略任务参数中的租户或身份。 */
    @Override
    public void executeAt(Map<String, Object> params, long systemJobId, Instant fireTime) {
        register(params, systemJobId, fireTime);
    }

    private void register(Map<String, Object> params, Long systemId, Instant fireTime) {
        if (params == null || params.get("agentJobId") == null) throw new BusinessException("缺少 Agent 任务编号");
        long id = Long.parseLong(params.get("agentJobId").toString());
        var job = access.route(id, systemId);
        ScheduleDispatcher.isolated(job.getTenantId(), () -> {
            queue.schedule(id, job.getTenantId(), job.getSysJobId(), ScheduleClock.at(fireTime));
            return null;
        });
    }
}
