package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.websocket.NotificationMessage;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

@Slf4j
@Component
public class AgentApprovalResumer {

    public record ApprovalCommitted(Long runId, Long userId, Long tenantId, boolean approved) {}

    private final AgentGraphRunner graphRunner;
    private final AgentRunEventBridge eventBridge;
    private final AiAgentRunMapper runMapper;
    private final NotificationService notifications;
    private final Executor executor;
    private final TransactionTemplate failureTransaction;

    public AgentApprovalResumer(AgentGraphRunner graphRunner, AgentRunEventBridge eventBridge,
                                AiAgentRunMapper runMapper, NotificationService notifications,
                                @Qualifier("agentApprovalExecutor") Executor executor,
                                PlatformTransactionManager transactionManager) {
        this.graphRunner = graphRunner;
        this.eventBridge = eventBridge;
        this.runMapper = runMapper;
        this.notifications = notifications;
        this.executor = executor;
        this.failureTransaction = new TransactionTemplate(transactionManager);
        failureTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener
    public void onApprovalCommitted(ApprovalCommitted approval) {
        try {
            executor.execute(() -> withTenant(approval.tenantId(), () -> resume(approval)));
        } catch (RejectedExecutionException e) {
            withTenant(approval.tenantId(), () ->
                    fail(approval, eventBridge.bridge(approval.userId(), approval.runId()), e));
        }
    }

    private void resume(ApprovalCommitted approval) {
        Long userId = approval.userId();
        Long runId = approval.runId();
        AgentRunEventBridge.Emitter emitter = eventBridge.bridge(userId, runId);
        try {
            send(userId, runId, "AGENT_RUN_STATUS",
                    approval.approved() ? "审批已通过" : "审批已驳回",
                    approval.approved() ? "正在继续执行…" : "运行已按驳回结论收尾");
            AiAgentRun finished = graphRunner.resume(runId, approval.approved(), emitter);
            if (!AiAgentRun.STATUS_WAITING_APPROVAL.equals(finished.getStatus())) {
                String answer = finished.getFinalAnswer();
                String content = answer == null ? finished.getErrorMsg()
                        : answer.length() > 200 ? answer.substring(0, 200) + "…" : answer;
                send(userId, runId, "AGENT_RUN",
                        AiAgentRun.STATUS_SUCCEEDED.equals(finished.getStatus()) ? "已完成" : "失败", content);
            }
        } catch (Exception e) {
            fail(approval, emitter, e);
        } finally {
            emitter.close();
        }
    }

    private void fail(ApprovalCommitted approval, AgentRunEventBridge.Emitter emitter, Exception error) {
        Long runId = approval.runId();
        String message = "审批后恢复执行失败";
        log.error("待办恢复执行失败 runId={}", runId, error);
        try {
            Integer updated = failureTransaction.execute(status ->
                    runMapper.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                            .eq(AiAgentRun::getId, runId)
                            .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING)
                            .set(AiAgentRun::getStatus, AiAgentRun.STATUS_FAILED)
                            .set(AiAgentRun::getErrorMsg, message)
                            .set(AiAgentRun::getEndTime, LocalDateTime.now())));
            if (Integer.valueOf(1).equals(updated)) {
                emitter.error(new IllegalStateException(message));
                send(approval.userId(), runId, "AGENT_RUN", "失败", message);
            }
        } catch (RuntimeException e) {
            log.error("审批恢复失败状态落库异常 runId={}", runId, e);
        } finally {
            emitter.close();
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

    private void withTenant(Long tenantId, Runnable action) {
        Long previousTenant = TenantContextHolder.getTenantId();
        boolean previousIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            action.run();
        } finally {
            TenantContextHolder.setTenantId(previousTenant);
            TenantContextHolder.setIgnore(previousIgnore);
        }
    }
}
