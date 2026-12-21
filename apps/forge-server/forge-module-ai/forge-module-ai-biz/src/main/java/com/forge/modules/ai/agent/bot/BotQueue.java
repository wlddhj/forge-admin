package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle;
import com.forge.modules.ai.agent.schedule.ScheduleLifecycle.Window;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.CANCELLED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.FAILED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.MANUAL;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.QUEUED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.RUNNING;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.SCHEDULE;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.SKIPPED;
import static com.forge.modules.ai.agent.schedule.ScheduleLifecycle.SUCCEEDED;

/**
 * 触发记录同时是一次额度的流水。所有变更先锁岗位再读尝试，不以本机锁或定时器保证唯一。
 * 只有领取者运行 Agent，已领取的任务过期后明确失败，不能凭超时自动重复执行。
 */
@Service
@RequiredArgsConstructor
public class BotQueue {
    static final String ACTIVE = "ACTIVE";
    static final String PAUSED = "PAUSED";
    static final String RESERVED = "RESERVED";
    static final String USED = "USED";
    static final String RELEASED = "RELEASED";

    private final BotAccess access;
    private final BotSchedule clock;
    private final AiBotMapper bots;
    private final AiBotExecutionMapper records;
    private final BotReportService reports;
    private final CostAdmission admission;

    /** 本岗位的记录查询必须带完整归属，含重试来源及草稿。 */
    static LambdaQueryWrapper<AiBotExecution> scope(AiBot bot) {
        return new LambdaQueryWrapper<AiBotExecution>().eq(AiBotExecution::getTenantId, bot.getTenantId())
                .eq(AiBotExecution::getBotId, bot.getId()).eq(AiBotExecution::getOwnerId, bot.getOwnerId());
    }

    static void version(AiBot bot, int revision) {
        if (revision != bot.getRevision()) throw new BusinessException(409, "岗位已更新，请刷新后重试");
    }

    /** 不允许把旧仓库的结果或重试窗口转移到后来绑定的服务身份或授权版本。 */
    static void requireBinding(AiBot bot, AiBotExecution row) {
        if (!Objects.equals(bot.getIdentityId(), row.getIdentityId())
                || !Objects.equals(bot.getIdentityRevision(), row.getIdentityRevision())) {
            throw new BusinessException(409, "岗位服务身份或授权已变化，请重新试跑");
        }
    }

    AiBotExecution get(AiBot bot, long id) {
        var row = records.selectOne(scope(bot).eq(AiBotExecution::getId, id));
        if (row == null) throw new BusinessException(404, "巡检记录不存在");
        return row;
    }

    AiBotExecution active(AiBot bot) {
        return records.selectOne(scope(bot).in(AiBotExecution::getState, QUEUED, RUNNING));
    }

    /** 手动试跑按分钟去重。重试只允许最新失败尝试产生一条后继记录，重复请求返回原编号。 */
    @Transactional(rollbackFor = Exception.class)
    public long manual(long id, int revision, Long retryId) {
        var bot = access.owned(id, true);
        version(bot, revision);
        var now = clock.now();
        var previous = retryId == null ? null : get(bot, retryId);
        if (previous != null) requireBinding(bot, previous);
        var window = previous == null ? new Window(now.truncatedTo(ChronoUnit.MINUTES), 1, MANUAL)
                : Window.retry(previous);
        // 即使本分钟已经提交，也不能用旧岗位结果代替新身份的试跑。
        access.asOperator(bot, false, () -> true);
        var existing = find(bot, window.time(), window.attempt());
        if (existing != null) {
            requireBinding(bot, existing);
            return existing.getId();
        }
        return reserve(bot, window, now);
    }

    /** 定时窗口与下一次触发时间原子提交。静默、忙碌和额度不足只记跳过，不调用模型。 */
    @Transactional(rollbackFor = Exception.class)
    public void tick(long botId, long tenant) {
        var bot = access.locked(botId, tenant);
        var now = clock.now();
        if (!ACTIVE.equals(bot.getState()) || bot.getNextFireTime() == null || bot.getNextFireTime().isAfter(now)) return;
        var window = clock.latest(bot, now);
        if (bots.update(null, new LambdaUpdateWrapper<AiBot>().eq(AiBot::getId, botId)
                .eq(AiBot::getTenantId, tenant).eq(AiBot::getNextFireTime, bot.getNextFireTime())
                .set(AiBot::getNextFireTime, window.plusHours(bot.getIntervalHours()))) != 1) {
            throw new BusinessException(409, "巡检窗口发生变化");
        }
        if (find(bot, window, 1) == null) reserve(bot, new Window(window, 1, SCHEDULE), now);
    }

    private AiBotExecution find(AiBot bot, LocalDateTime window, int attempt) {
        return records.selectOne(scope(bot).eq(AiBotExecution::getWindowTime, window)
                .eq(AiBotExecution::getAttemptNo, attempt));
    }

    private long reserve(AiBot bot, Window window, LocalDateTime now) {
        String skip = null;
        if (SCHEDULE.equals(window.trigger()) && (clock.quiet(bot, window.time()) || clock.quiet(bot, now))) {
            skip = "处于静默时段";
        } else if (active(bot) != null) {
            skip = "该岗位已有巡检在排队或执行";
        } else if (records.selectCount(scope(bot).eq(AiBotExecution::getBudgetDay, now.toLocalDate())
                .in(AiBotExecution::getBudgetState, RESERVED, USED)) >= bot.getDailyLimit()) {
            skip = "今日额度已用完，次日恢复";
        } else {
            skip = admission.rejection(bot.getTenantId());
        }
        var row = new AiBotExecution();
        ScheduleLifecycle.enqueue(row, bot.getTenantId(), window, now, skip);
        row.setBotId(bot.getId());
        row.setOwnerId(bot.getOwnerId());
        row.setIdentityId(bot.getIdentityId());
        row.setIdentityRevision(bot.getIdentityRevision());
        row.setRevision(bot.getRevision());
        row.setBudgetDay(now.toLocalDate());
        row.setBudgetState(skip == null ? RESERVED : RELEASED);
        row.setDailyLimit(bot.getDailyLimit());
        records.insert(row);
        return row.getId();
    }

    /** 领取前复核队列截止、日期和调度状态，过期的运行不自动重放。 */
    @Transactional(rollbackFor = Exception.class)
    public Claim claim(Route route) {
        var bot = access.locked(route.targetId(), route.tenantId());
        var row = get(bot, route.executionId());
        var now = clock.now();
        if (!List.of(QUEUED, RUNNING).contains(row.getState())) return null;
        if (ScheduleLifecycle.expired(row, now) || !row.getBudgetDay().equals(now.toLocalDate())) {
            end(row, FAILED, "排队或执行超时，请核对运行记录后重试", null);
            return null;
        }
        // 拿锁前其他线程可能已续期，收尾路由无权在调度线程领取模型执行。
        if (route.expiryOnly() || !QUEUED.equals(row.getState())) return null;
        if (SCHEDULE.equals(row.getTriggerType()) && (!ACTIVE.equals(bot.getState()) || clock.quiet(bot, now))) {
            end(row, SKIPPED, "岗位已暂停或进入静默时段", null);
            return null;
        }
        if (!RESERVED.equals(row.getBudgetState())) throw new BusinessException("缺少预留额度");
        requireBinding(bot, row);
        var executor = access.executor(bot.getTemplateCode());
        // 模板随部署下线时终结旧尝试、释放预留并暂停原版本，不将其误派给另一种执行器。
        if (executor == null) {
            end(row, FAILED, "岗位模板不可用，请核对部署配置", null);
            if (ACTIVE.equals(bot.getState()) && Objects.equals(row.getRevision(), bot.getRevision())) changeState(bot, false);
            return null;
        }
        if (!ScheduleLifecycle.claim(row, now, executor.leaseSeconds())) return null;
        persist(row);
        return new Claim(bot, row, executor);
    }

    /** 领取结果只在工作线程中传递，不接收用户指定的身份。 */
    public record Claim(AiBot bot, AiBotExecution execution, BotExecutor<?, ?> executor) {
        boolean scheduled() { return SCHEDULE.equals(execution.getTriggerType()); }
    }

    /** 运行插入后先关联流水再请求模型，已取消或跨日的预留不能启动新运行。 */
    @Transactional(rollbackFor = Exception.class)
    public void started(Claim claim, long runId) {
        var bot = access.locked(claim.bot().getId(), claim.bot().getTenantId());
        var row = running(bot, claim.execution().getId());
        if (!RESERVED.equals(row.getBudgetState()) || !clock.now().toLocalDate().equals(row.getBudgetDay())) {
            throw new BusinessException("本次额度已过期");
        }
        ScheduleLifecycle.bind(row, runId, clock.now());
        row.setBudgetState(USED);
        persist(row);
    }

    /** 工具执行前重读当前记录，不接受工作线程内的旧状态。 */
    AiBotExecution running(AiBot bot, long id) {
        var row = get(bot, id);
        requireBinding(bot, row);
        ScheduleLifecycle.requireRunning(row, clock.now());
        return row;
    }

    /** 终态只可写入一次。取消或超时后迟到的模型响应不能发布为草稿。 */
    @Transactional(rollbackFor = Exception.class)
    public void complete(Claim claim, String draft, String message, boolean pause, Long metric) {
        var bot = access.locked(claim.bot().getId(), claim.bot().getTenantId());
        var row = get(bot, claim.execution().getId());
        if (!RUNNING.equals(row.getState())) return;
        if (!row.getDeadlineTime().isAfter(clock.now())) {
            end(row, FAILED, "执行超时，请核对运行记录后重试", null);
            return;
        }
        if (draft != null && (draft.isBlank() || draft.length() > 8000 || row.getRunId() == null)) {
            throw new BusinessException("汇报草稿或运行编号无效");
        }
        end(row, draft == null ? FAILED : SUCCEEDED, message, draft);
        // 只登记成功周期的事件，和草稿一起提交。权限复核、提审及投递在后续独立事务内进行。
        if (draft != null && claim.scheduled()) reports.completed(bot, row, metric);
        if (pause && ACTIVE.equals(bot.getState()) && Objects.equals(row.getRevision(), bot.getRevision())) {
            changeState(bot, false);
        }
    }

    /** 负责人可以中止排队和在途结果，不回收已经启动的 Agent 次数。 */
    @Transactional(rollbackFor = Exception.class)
    public void cancel(long botId, long id) {
        var row = get(access.owned(botId, true), id);
        if (CANCELLED.equals(row.getState())) return;
        if (!List.of(QUEUED, RUNNING).contains(row.getState())) throw new BusinessException(409, "巡检已结束");
        end(row, CANCELLED, "负责人已取消", null);
    }

    // 已持有岗位行锁。若尝试被外部移除，必须让本次领取或结算整体回滚。
    private void persist(AiBotExecution row) {
        if (records.updateById(row) != 1) throw new BusinessException(409, "巡检记录已变更");
    }

    private void end(AiBotExecution row, String state, String message, String draft) {
        ScheduleLifecycle.finish(row, state, message, clock.now());
        row.setDraft(draft);
        if (row.getRunId() == null) row.setBudgetState(RELEASED);
        persist(row);
    }

    /** 暂停同时撤销当次周期巡检。显式手动试跑不依赖周期是否启用。 */
    @Transactional(rollbackFor = Exception.class)
    public void toggle(long botId, int revision, boolean enabled) {
        var bot = access.owned(botId, true);
        version(bot, revision);
        if (enabled == ACTIVE.equals(bot.getState())) return;
        if (enabled) {
            access.asOperator(bot, true, () -> true);
        } else {
            var current = active(bot);
            if (current != null && SCHEDULE.equals(current.getTriggerType())) {
                end(current, CANCELLED, "暂停时已取消本次周期巡检", null);
            }
        }
        changeState(bot, enabled);
    }

    private void changeState(AiBot bot, boolean enabled) {
        if (bots.update(null, new LambdaUpdateWrapper<AiBot>().eq(AiBot::getTenantId, bot.getTenantId())
                .eq(AiBot::getId, bot.getId()).eq(AiBot::getRevision, bot.getRevision())
                .set(AiBot::getRevision, bot.getRevision() + 1).set(AiBot::getState, enabled ? ACTIVE : PAUSED)
                .set(AiBot::getNextFireTime, enabled ? clock.first(bot, clock.now()) : null)) != 1) {
            throw new BusinessException(409, "岗位已更新，请刷新");
        }
    }
}
