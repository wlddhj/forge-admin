package com.forge.modules.ai.agent.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.schedule.ScheduleDispatcher;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import com.forge.modules.ai.dto.agent.JobExecution.RunLink;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 任务由同租户有权用户管理。后台仅使用库内租户，触发人的授权不传递给模型或工具。 */
@Component
@RequiredArgsConstructor
public class JobAccess {
    private final AiAgentJobMapper jobs;
    private final AiAgentJobExecutionMapper records;
    private final TenantProperties tenants;
    private final TenantApi tenantApi;
    private final AgentTaskActor actor;

    /** 管理入口拒绝无身份、无租户和跨租户请求。 */
    public long tenant() {
        var user = UserContext.get();
        if (user == null || user.getUserId() == null || user.getUserId() <= 0) throw new BusinessException(403, "缺少任务操作人");
        if (!Boolean.TRUE.equals(tenants.getEnable())) return 1L;
        Long tenant = TenantContextHolder.getTenantId();
        if (tenant == null || tenant <= 0 || TenantContextHolder.isIgnore()
                || !user.isPlatformAdmin() && !tenant.equals(user.getTenantId())) {
            throw new BusinessException(403, "请选择有效的任务租户");
        }
        return tenant;
    }

    /** 共享调度查询身份，不授予查询权。执行历史和任务中心分别复核 ai:agent:query，执行人 0 不能作为访问者。 */
    public Reader reader() {
        long tenant = tenant();
        var user = UserContext.get();
        return new Reader(tenant, user.getUserId(), user.isAdmin());
    }

    /** 在当前租户内批量补齐自动化中心的计划摘要，不查询指令、调度器编号等配置。 */
    public List<AiAgentJob> summaries(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        var rows = jobs.selectList(new LambdaQueryWrapper<AiAgentJob>()
                .select(AiAgentJob::getId, AiAgentJob::getJobName, AiAgentJob::getAgentCode,
                        AiAgentJob::getTeamCode, AiAgentJob::getCronExpression, AiAgentJob::getStatus,
                        AiAgentJob::getLastRunId)
                .eq(AiAgentJob::getTenantId, tenant()).in(AiAgentJob::getId, ids));
        fillRunAccess(rows);
        return rows;
    }

    /** 按页批量判断最近运行的可见性，需同时匹配任务和运行，避免误用其他任务的结果。 */
    void fillRunAccess(List<AiAgentJob> page) {
        var ids = page.stream().map(AiAgentJob::getLastRunId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return;
        var links = Set.copyOf(records.readableRuns(reader(), ids));
        for (var job : page) {
            job.setLastRunReadable(job.getLastRunId() != null && links.contains(new RunLink(job.getId(), job.getLastRunId())));
        }
    }

    /** 仅针对无登录用户的任务补充归属校验。每次打开详情或步骤均重新核验当前租户与执行流水。 */
    public boolean canReadRun(AiAgentRun run) {
        if (!Long.valueOf(0).equals(run.getUserId()) || run.getConversationId() != null) return false;
        var reader = reader();
        return Objects.equals(run.getTenantId(), reader.tenantId())
                && !records.readableRuns(reader, List.of(run.getId())).isEmpty();
    }

    /** 先锁任务后读尝试，避免编辑、删除、领取和取消并发覆盖。 */
    public AiAgentJob require(long id, boolean lock) { return lookup(id, tenant(), lock); }

    AiAgentJob locked(long id, long tenant) { return lookup(id, tenant, true); }

    private AiAgentJob lookup(long id, long tenant, boolean lock) {
        var job = jobs.selectOne(new LambdaQueryWrapper<AiAgentJob>().eq(AiAgentJob::getId, id)
                .eq(AiAgentJob::getTenantId, tenant).last(lock, "FOR UPDATE"));
        if (job == null) throw new BusinessException(404, "任务不存在");
        return job;
    }

    /** 仅 Quartz 跨租户定位。先匹配系统任务编号，进入租户后加锁再核对一次。 */
    AiAgentJob route(long jobId, Long systemId) {
        if (!TenantContextHolder.isIgnore()) throw new BusinessException(403, "缺少调度上下文");
        var job = jobs.selectOne(new LambdaQueryWrapper<AiAgentJob>()
                .select(AiAgentJob::getId, AiAgentJob::getTenantId, AiAgentJob::getSysJobId)
                .eq(AiAgentJob::getId, jobId).eq(systemId != null, AiAgentJob::getSysJobId, systemId));
        if (job == null || job.getTenantId() == null || job.getTenantId() <= 0
                || job.getSysJobId() == null || systemId != null && !Objects.equals(job.getSysJobId(), systemId)) {
            throw new BusinessException(404, "调度任务不可用");
        }
        return job;
    }

    /** 等待期间撤权则拒绝启动，复核结束立即清理用户，继续以无登录用户执行。 */
    void authorize(long tenant, long requester, String trigger) {
        // 只有可信周期触发可省略操作人，异常数据不能绕过手动触发复核。
        boolean scheduled = ScheduleLifecycle.SCHEDULE.equals(trigger) && requester == 0;
        boolean requested = (ScheduleLifecycle.MANUAL.equals(trigger) || ScheduleLifecycle.RETRY.equals(trigger))
                && requester > 0;
        if (!scheduled && !requested) {
            throw new BusinessException(403, "调度触发身份无效");
        }
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        if (requested) ScheduleDispatcher.isolated(tenant, () -> {
            actor.restore(requester, tenant, "ai:agent:job:run");
            return null;
        });
    }
}
