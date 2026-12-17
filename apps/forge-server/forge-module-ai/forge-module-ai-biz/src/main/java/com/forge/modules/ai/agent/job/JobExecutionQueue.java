package com.forge.modules.ai.agent.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle.Window;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.dto.agent.JobExecution;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentJobExecution;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentJobMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.CANCELLED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.FAILED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.MANUAL;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.QUEUED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.RUNNING;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.SCHEDULE;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.SUCCEEDED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.WAITING_APPROVAL;

/** 通用任务的调度事务。任务行锁保护窗口和关联，运行状态的条件更新同时保护原审批流程。 */
@Service
@RequiredArgsConstructor
public class JobExecutionQueue {
    private final JobAccess access;
    private final AiAgentJobMapper jobs;
    private final AiAgentJobExecutionMapper records;
    private final AiAgentRunMapper runs;
    private final AiAgentTodoMapper todos;
    private final ScheduleClock clock;
    private final CostAdmission admission;

    /** 同步入口在提交事务内直接领取，后台轮询不可能再次执行同一尝试。 */
    public record Claim(AiAgentJob job, AiAgentJobExecution row) {
        Route route() { return new Route(job.getTenantId(), job.getId(), row.getId()); }
    }

    private LambdaQueryWrapper<AiAgentJobExecution> scope(AiAgentJob job) {
        return new LambdaQueryWrapper<AiAgentJobExecution>()
                .eq(AiAgentJobExecution::getTenantId, job.getTenantId()).eq(AiAgentJobExecution::getJobId, job.getId());
    }

    private AiAgentJobExecution get(AiAgentJob job, long id) {
        var row = records.selectOne(scope(job).eq(AiAgentJobExecution::getId, id));
        if (row == null) throw new BusinessException(404, "执行记录不存在");
        return row;
    }

    /** 仅返回当前租户的摘要。审批后展示关联运行的实时状态，控制权限以原调度流水为准。 */
    public PageResult<JobExecution> history(long id, long page, long size) {
        access.require(id, false);
        var result = records.history(new Page<>(page, size), access.reader(), id);
        return PageResult.of(result.getRecords(), result.getTotal(), page, size);
    }

    /** 在持有任务行锁的配置事务中调用，禁止改写尚未结束的任务输入或删除其归属。 */
    void requireIdle(AiAgentJob job) {
        if (active(job) != null) throw new BusinessException(409, "请先取消任务或等待本次执行结束");
    }

    private AiAgentJobExecution active(AiAgentJob job) {
        return records.selectOne(scope(job).in(AiAgentJobExecution::getState, QUEUED, RUNNING));
    }

    /** 系统调度只登记启用且仍绑定原系统任务的窗口。禁用后到达的旧回调直接退出。 */
    @Transactional(rollbackFor = Exception.class)
    public void schedule(long id, long tenant, long systemId, LocalDateTime fireTime) {
        var job = access.locked(id, tenant);
        if (!Objects.equals(job.getSysJobId(), systemId) || !Integer.valueOf(1).equals(job.getStatus())) return;
        reserve(job, new Window(fireTime, 1, SCHEDULE), 0L, false);
    }

    /** 手动与重试均从登录上下文取触发人，调度执行身份不随触发者变化。 */
    @Transactional(rollbackFor = Exception.class)
    public long submit(long id, Long retryId) {
        var job = access.require(id, true);
        var window = retryId == null ? new Window(clock.now(), 1, MANUAL) : Window.retry(get(job, retryId));
        return reserve(job, window, UserContext.getCurrentUserId(), false).getId();
    }

    /** 保留原同步运行契约，重复提交不再调用模型。 */
    @Transactional(rollbackFor = Exception.class)
    public Claim immediate(long id) {
        var job = access.require(id, true);
        var row = reserve(job, new Window(clock.now(), 1, MANUAL), UserContext.getCurrentUserId(), true);
        return new Claim(job, row);
    }

    private AiAgentJobExecution reserve(AiAgentJob job, Window window, long requesterId, boolean immediate) {
        var existing = records.selectOne(scope(job).eq(AiAgentJobExecution::getWindowTime, window.time())
                .eq(AiAgentJobExecution::getAttemptNo, window.attempt()));
        if (existing != null) {
            if (immediate) throw new BusinessException(409, "该窗口已提交，请查看执行记录");
            return existing;
        }
        var now = clock.now();
        var row = new AiAgentJobExecution();
        row.setJobId(job.getId());
        row.setRequesterId(requesterId);
        ScheduleLifecycle.enqueue(row, job.getTenantId(), window, now, active(job) == null
                ? admission.rejection(job.getTenantId()) : "已有尝试排队或执行");
        if (immediate && !ScheduleLifecycle.claim(row, now, 120)) throw new BusinessException(409, "当前任务无法领取");
        if (records.insert(row) != 1) throw new BusinessException("任务提交失败");
        return row;
    }

    /** 只在真正取得池线程后领取，晚到的线程、过期尝试均不得重放。 */
    @Transactional(rollbackFor = Exception.class)
    public Claim claim(Route route) {
        var job = access.locked(route.targetId(), route.tenantId());
        var row = get(job, route.executionId());
        var now = clock.now();
        if (!List.of(QUEUED, RUNNING).contains(row.getState())) return null;
        if (ScheduleLifecycle.expired(row, now)) {
            timeout(row);
            return null;
        }
        // 拿锁前其他线程可能已续期，收尾路由无权在调度线程领取模型执行。
        if (route.expiryOnly() || !QUEUED.equals(row.getState())) return null;
        if (SCHEDULE.equals(row.getTriggerType()) && !Integer.valueOf(1).equals(job.getStatus())) {
            end(row, CANCELLED, "停用时已取消排队的周期任务");
            return null;
        }
        if (!ScheduleLifecycle.claim(row, now, 120)) return null;
        persist(row);
        return new Claim(job, row);
    }

    /** 停止后立即撤销尚未启动的周期任务。手动任务及已经开始的执行须显式取消。 */
    void stopQueued(AiAgentJob job) {
        var row = active(job);
        if (row != null && QUEUED.equals(row.getState()) && SCHEDULE.equals(row.getTriggerType())) {
            end(row, CANCELLED, "停用时已取消排队的周期任务");
        }
    }

    /** Agent 入库后、首次请求前绑定运行。只更新最近编号，避免覆盖用户刚保存的配置。 */
    @Transactional(rollbackFor = Exception.class)
    public void started(Route route, long runId, int timeoutSeconds) {
        var job = access.locked(route.targetId(), route.tenantId());
        var row = get(job, route.executionId());
        var now = clock.now();
        ScheduleLifecycle.bind(row, runId, now);
        // 执行上限由 Agent 决定，预留一分钟用于步骤落库和正常收尾。
        row.setDeadlineTime(now.plusSeconds(Math.max(1, timeoutSeconds)).plusMinutes(1));
        persist(row);
        if (jobs.update(null, new LambdaUpdateWrapper<AiAgentJob>().eq(AiAgentJob::getId, job.getId())
                .eq(AiAgentJob::getTenantId, job.getTenantId()).set(AiAgentJob::getLastRunId, runId)) != 1) {
            throw new BusinessException(409, "任务已发生变更");
        }
    }

    /** 在实际执行线程重新读取状态，禁止取消后继续分派模型和工具调用。 */
    public void check(Route route) {
        var row = records.selectOne(new LambdaQueryWrapper<AiAgentJobExecution>()
                .select(AiAgentJobExecution::getState, AiAgentJobExecution::getDeadlineTime)
                .eq(AiAgentJobExecution::getTenantId, route.tenantId()).eq(AiAgentJobExecution::getJobId, route.targetId())
                .eq(AiAgentJobExecution::getId, route.executionId()));
        if (row == null) throw new BusinessException(404, "执行记录不存在");
        ScheduleLifecycle.requireRunning(row, clock.now());
    }

    /** 手动取消与审批移交争用同一运行的 RUNNING 状态，审批先完成时不得撤回或重复提交。 */
    @Transactional(rollbackFor = Exception.class)
    public void cancel(long jobId, long executionId) {
        var row = get(access.require(jobId, true), executionId);
        if (CANCELLED.equals(row.getState())) return;
        if (!List.of(QUEUED, RUNNING).contains(row.getState())
                || row.getRunId() != null && !stopRun(row, CANCELLED, "调度执行已取消")) {
            throw new BusinessException(409, "运行已结束或移交审批，请刷新记录");
        }
        end(row, CANCELLED, "已取消本次执行");
    }

    private boolean stopRun(AiAgentJobExecution row, String state, String message) {
        if (!RUNNING.equals(lockedRunState(row))) return false;
        return runs.update(null, new LambdaUpdateWrapper<AiAgentRun>().eq(AiAgentRun::getId, row.getRunId())
                .eq(AiAgentRun::getTenantId, row.getTenantId()).eq(AiAgentRun::getUserId, 0L)
                .in(AiAgentRun::getTriggerType, MANUAL, "SCHEDULED").eq(AiAgentRun::getStatus, RUNNING)
                .set(AiAgentRun::getStatus, state).set(AiAgentRun::getErrorMsg, message)
                .set(AiAgentRun::getEndTime, clock.now())) == 1;
    }

    /** 收尾以持久化运行状态为准，防止运行提交成功后进程崩溃被误判为可重试失败。 */
    @Transactional(rollbackFor = Exception.class)
    public void complete(Route route) {
        var row = get(access.locked(route.targetId(), route.tenantId()), route.executionId());
        if (!RUNNING.equals(row.getState())) return;
        if (row.getRunId() == null) {
            end(row, FAILED, "未启动，请核对租户、触发权限和 Agent 或团队配置");
        } else {
            reconcile(row);
        }
    }

    private void timeout(AiAgentJobExecution row) {
        if (row.getRunId() == null || stopRun(row, FAILED, "调度执行超时")) {
            end(row, FAILED, "排队或运行超时，未自动重放");
        } else {
            reconcile(row);
        }
    }

    /**
     * 审批恢复会把运行从 WAITING_APPROVAL 改回 RUNNING，单看状态会误取消审批后的操作。
     * 锁运行后用当前读检查已持久化的待办，包含已办理的记录。待审批时不争用办理方的待办锁。
     */
    private String lockedRunState(AiAgentJobExecution row) {
        var run = runs.selectOne(new LambdaQueryWrapper<AiAgentRun>().select(AiAgentRun::getStatus)
                .eq(AiAgentRun::getId, row.getRunId()).eq(AiAgentRun::getTenantId, row.getTenantId())
                .eq(AiAgentRun::getUserId, 0L).in(AiAgentRun::getTriggerType, MANUAL, "SCHEDULED").last("FOR UPDATE"));
        if (run == null) return null;
        if (WAITING_APPROVAL.equals(run.getStatus())) return WAITING_APPROVAL;
        var approvals = todos.selectList(new LambdaQueryWrapper<AiAgentTodo>().select(AiAgentTodo::getId)
                .eq(AiAgentTodo::getTenantId, row.getTenantId()).eq(AiAgentTodo::getRunId, row.getRunId())
                .last("FOR UPDATE"));
        return approvals.isEmpty() ? run.getStatus() : WAITING_APPROVAL;
    }

    private void reconcile(AiAgentJobExecution row) {
        String status = lockedRunState(row);
        if (status == null) {
            end(row, CANCELLED, "无法核对原运行，已停止，请人工核查");
            return;
        }
        switch (status) {
            case SUCCEEDED -> end(row, SUCCEEDED, "运行已完成");
            // 移交后由审批队列独占恢复权。保留移交标记，历史查询按关联运行展示后续结果。
            case WAITING_APPROVAL -> end(row, WAITING_APPROVAL, "已移交人工待办");
            case CANCELLED -> end(row, CANCELLED, "运行已取消");
            case FAILED, AiAgentRun.STATUS_INVALID_OUTPUT -> end(row, FAILED, "运行失败，请核对关联运行后再重试");
            case RUNNING -> { /* 保留在途状态，由超时扫描收尾。 */ }
            default -> end(row, CANCELLED, "运行状态无法确认，请人工核查");
        }
    }

    private void end(AiAgentJobExecution row, String state, String message) {
        ScheduleLifecycle.finish(row, state, message, clock.now());
        persist(row);
    }

    private void persist(AiAgentJobExecution row) {
        if (records.updateById(row) != 1) throw new BusinessException(409, "任务记录已变更");
    }
}
