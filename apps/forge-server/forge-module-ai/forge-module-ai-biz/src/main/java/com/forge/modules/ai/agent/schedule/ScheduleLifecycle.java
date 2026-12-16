package com.forge.modules.ai.agent.schedule;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.entity.ScheduleAttempt;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 两种调度来源共用窗口、领取和终态规则。调用方须先锁定所属任务或岗位，
 * 在同一短事务内保存流水及业务字段，模型和工具均在事务外运行。
 */
public final class ScheduleLifecycle {
    public static final String MANUAL = "MANUAL";
    public static final String SCHEDULE = "SCHEDULE";
    public static final String RETRY = "RETRY";
    public static final String QUEUED = "QUEUED";
    public static final String RUNNING = "RUNNING";
    public static final String SUCCEEDED = "SUCCEEDED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String SKIPPED = "SKIPPED";
    public static final String WAITING_APPROVAL = "WAITING_APPROVAL";
    private static final Set<String> FINAL = Set.of(SUCCEEDED, FAILED, CANCELLED, SKIPPED, WAITING_APPROVAL);

    private ScheduleLifecycle() {}

    /** 手动与周期按同一窗口去重。一次失败只能产生一个直接后继，由来源表唯一索引兜底。 */
    public record Window(LocalDateTime time, int attempt, String trigger) {
        /** 当前配置重试，沿用原窗口，不能复用原始输入或工具结果。 */
        public static Window retry(ScheduleAttempt previous) {
            if (!FAILED.equals(previous.getState())) throw new BusinessException(409, "仅失败记录可重试");
            return new Window(previous.getWindowTime(), previous.getAttemptNo() + 1, RETRY);
        }
    }

    /** 手动冲突直接提示，周期冲突保留跳过原因。领取前最多等待两分钟。 */
    public static void enqueue(ScheduleAttempt row, long tenant, Window window, LocalDateTime now, String skip) {
        if (skip != null && !SCHEDULE.equals(window.trigger())) throw new BusinessException(409, skip);
        row.setTenantId(tenant);
        row.setWindowTime(window.time());
        row.setAttemptNo(window.attempt());
        row.setTriggerType(window.trigger());
        row.setCreateTime(now);
        row.setDeadlineTime(now.plusMinutes(2));
        row.setState(QUEUED);
        if (skip != null) finish(row, SKIPPED, skip, now);
    }

    /** 过期只允许收尾，不允许重新领取运行中的尝试。 */
    public static boolean expired(ScheduleAttempt row, LocalDateTime now) {
        return !row.getDeadlineTime().isAfter(now);
    }

    /** 工作线程拿到执行权时才启动执行期限。重复投递或取消返回 false。 */
    public static boolean claim(ScheduleAttempt row, LocalDateTime now, long seconds) {
        if (!QUEUED.equals(row.getState()) || expired(row, now)) return false;
        row.setState(RUNNING);
        row.setDeadlineTime(now.plusSeconds(seconds));
        return true;
    }

    /** 启动、调用和重试前从数据库重读，阻止已被取消或收尾的工作继续。 */
    public static void requireRunning(ScheduleAttempt row, LocalDateTime now) {
        if (!RUNNING.equals(row.getState()) || expired(row, now)) throw new BusinessException(409, "本次执行已停止");
    }

    /** 每一次尝试只允许关联一个运行编号。 */
    public static void bind(ScheduleAttempt row, long runId, LocalDateTime now) {
        requireRunning(row, now);
        if (row.getRunId() != null) throw new BusinessException(409, "本次执行已关联运行");
        row.setRunId(runId);
    }

    /** 统一终态门槛，审批交接后由 Agent 审批链维护运行结果，调度不重放。 */
    public static void finish(ScheduleAttempt row, String state, String message, LocalDateTime now) {
        if (!FINAL.contains(state) || !(QUEUED.equals(row.getState()) || RUNNING.equals(row.getState()))) {
            throw new BusinessException(409, "执行状态已变化");
        }
        row.setState(state);
        row.setMessage(message);
        row.setFinishTime(now);
    }
}
