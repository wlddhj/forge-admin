package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.web.websocket.NotificationMessage;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue.ApprovalCommitted;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue.Lease;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** 领取已提交的审批并恢复图。通知仅用于界面更新，失败不影响持久化结果。 */
@Slf4j
@Component
public class AgentApprovalResumer {
    private static final int MAX_ATTEMPTS = 5;

    private final AgentApprovalQueue queue;
    private final AgentGraphRunner graphRunner;
    private final AgentRunEventBridge eventBridge;
    private final AiAgentRunMapper runMapper;
    private final NotificationService notifications;
    private final AgentTaskActor actor;
    private final Executor executor;
    private final Set<Long> submitted = ConcurrentHashMap.newKeySet();
    private final Map<Long, Lease> running = new ConcurrentHashMap<>();

    public AgentApprovalResumer(AgentApprovalQueue queue, AgentGraphRunner graphRunner, AgentRunEventBridge eventBridge,
                                AiAgentRunMapper runMapper, NotificationService notifications, AgentTaskActor actor,
                                @Qualifier("agentApprovalExecutor") Executor executor) {
        this.queue = queue;
        this.graphRunner = graphRunner;
        this.eventBridge = eventBridge;
        this.runMapper = runMapper;
        this.notifications = notifications;
        this.actor = actor;
        this.executor = executor;
    }

    /** 提交后的快速唤醒。宕机、拒绝入池或通知丢失都由后续扫描补偿。 */
    @TransactionalEventListener
    public void onApprovalCommitted(ApprovalCommitted approval) {
        offer(approval.todoId(), approval.tenantId());
    }

    /** 审批续租使用独立调度池，避免业务命令或普通轮询延误心跳。 */
    @Scheduled(fixedDelay = 10_000, scheduler = "agentLeaseScheduler")
    public void heartbeat() {
        for (var lease : running.values()) {
            try {
                lease.heartbeat();
            } catch (RuntimeException e) {
                log.warn("Agent 审批续租失败 todoId={} errorType={}", lease.todoId(), e.getClass().getSimpleName());
            }
        }
    }

    /** 补扫重启遗留或尚未领取的审批。 */
    @Scheduled(fixedDelayString = "${forge.ai.agent.approval-poll-ms:3000}",
            initialDelayString = "${forge.ai.agent.approval-poll-ms:3000}")
    public void recover() {
        for (var job : queue.findRunnable()) {
            if (!offer(job.getTodoId(), job.getTenantId())) return;
        }
    }

    private boolean offer(Long todoId, Long tenantId) {
        if (!submitted.add(todoId)) return true;
        try {
            executor.execute(() -> process(todoId, tenantId));
            return true;
        } catch (RejectedExecutionException saturated) {
            submitted.remove(todoId);
            return false;
        }
    }

    private void process(Long todoId, Long tenantId) {
        try {
            var lease = queue.claim(todoId, tenantId);
            if (lease == null) return;
            running.put(todoId, lease);
            AgentApprovalQueue.withTenant(tenantId, () -> {
                resume(lease);
                return null;
            });
        } catch (AgentApprovalQueue.LeaseLost stale) {
            log.debug("Agent 审批租约已失效 todoId={}", todoId);
        } catch (RuntimeException e) {
            // 持久化异常时保留记录，停止续租后由后续扫描从最后检查点接手。
            log.warn("Agent 审批暂未完成 todoId={} errorType={}", todoId, e.getClass().getSimpleName());
        } finally {
            running.remove(todoId);
            submitted.remove(todoId);
        }
    }

    private void resume(Lease lease) {
        var run = runMapper.selectById(lease.runId());
        if (run == null || !AiAgentRun.STATUS_RUNNING.equals(run.getStatus())) {
            lease.complete(() -> null);
            return;
        }
        Long userId = run.getUserId();
        Long runId = run.getId();
        var previousUser = UserContext.get();
        var previousSecurity = SecurityContextHolder.getContext();
        try (var emitter = eventBridge.bridge(userId, runId)) {
            try {
                if (lease.legacyUnverified()) {
                    fail(lease, emitter, userId, "旧版审批的工具执行状态无法确认，请重新发起");
                    return;
                }
                if (lease.attempts() > MAX_ATTEMPTS) {
                    fail(lease, emitter, userId, "审批恢复超过重试次数，请重新发起");
                    return;
                }
                // 定时任务沿用系统身份。会话恢复以原发起人的最新权限执行，审批人不能代授执行权限。
                if ("CONVERSATION".equals(run.getTriggerType()) || (userId != null && userId > 0)) {
                    SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
                    actor.restore(userId, lease.tenantId(), "ai:agent:run");
                }
                send(userId, runId, "AGENT_RUN_STATUS", lease.approved() ? "审批已通过" : "审批已驳回",
                        lease.approved() ? "正在继续执行…" : "运行已按驳回结论收尾");
                var finished = graphRunner.resume(lease, emitter);
                if (!AiAgentRun.STATUS_WAITING_APPROVAL.equals(finished.getStatus())) {
                    String answer = finished.getFinalAnswer();
                    String content = answer == null ? finished.getErrorMsg()
                            : answer.length() > 200 ? answer.substring(0, 200) + "…" : answer;
                    send(userId, runId, "AGENT_RUN",
                            AiAgentRun.STATUS_SUCCEEDED.equals(finished.getStatus()) ? "已完成" : "失败", content);
                }
            } catch (RuntimeException e) {
                if (findCause(e, AgentApprovalQueue.LeaseLost.class) || findCause(e, DataAccessException.class)) {
                    throw e;
                }
                log.warn("Agent 审批恢复失败 runId={} errorType={}", runId, e.getClass().getSimpleName());
                String message = e instanceof BusinessException denied && Integer.valueOf(403).equals(denied.getCode())
                        ? denied.getMessage() : findCause(e, ApprovalToolJournal.UncertainResult.class)
                        ? "工具执行结果无法确认，已停止恢复以避免重复调用" : "审批后恢复执行失败，请重新发起";
                String code = findCause(e, ApprovalToolJournal.UncertainResult.class)
                        ? "UNCERTAIN" : AgentChatIssue.classify(e, false);
                fail(lease, emitter, userId, message, code);
            }
        } finally {
            if (previousUser == null) UserContext.clear();
            else UserContext.set(previousUser);
            SecurityContextHolder.setContext(previousSecurity);
        }
    }

    /** 图框架和工具线程会包装异常，按原始原因决定补扫或安全收尾。 */
    public static boolean findCause(Throwable error, Class<? extends Throwable> type) {
        for (int depth = 0; error != null && depth < 16; depth++, error = error.getCause()) {
            if (type.isInstance(error)) return true;
        }
        return false;
    }

    private void fail(Lease lease, AgentRunEventBridge.Emitter emitter, Long userId, String message) {
        fail(lease, emitter, userId, message, "UNCERTAIN");
    }

    // 与终态原子保存，供断线补读。旧凭据及超过恢复次数的任务无法确认是否已执行。
    private void fail(Lease lease, AgentRunEventBridge.Emitter emitter, Long userId, String message, String code) {
        int updated = lease.complete(() -> runMapper.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, lease.runId()).eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING)
                .set(AiAgentRun::getStatus, AiAgentRun.STATUS_FAILED).set(AiAgentRun::getErrorMsg, message)
                .set(AiAgentRun::getFailureCode, code)
                .set(AiAgentRun::getEndTime, LocalDateTime.now())));
        if (updated == 1) {
            emitter.failed(code);
            send(userId, lease.runId(), "AGENT_RUN", "失败", message);
        }
    }

    private void send(Long userId, Long runId, String type, String title, String content) {
        try {
            NotificationMessage message = new NotificationMessage();
            message.setType(type);
            message.setTitle("Agent 运行 #" + runId + " " + title);
            message.setContent(content);
            message.setRelatedId(runId);
            message.setTimestamp(System.currentTimeMillis());
            notifications.sendToUser(userId, message);
        } catch (RuntimeException e) {
            log.warn("Agent 状态推送失败 runId={}", runId, e);
        }
    }
}
