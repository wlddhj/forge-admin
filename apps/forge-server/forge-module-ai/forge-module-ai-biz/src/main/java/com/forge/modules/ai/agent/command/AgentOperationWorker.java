package com.forge.modules.ai.agent.command;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.entity.AiAgentOperation;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 恢复已批准的本地数据库命令。行锁内同步提交领域写入、命令完成和运行终态。 */
@Slf4j
@Component
@EnableScheduling
@RequiredArgsConstructor
public class AgentOperationWorker {
    private final AiAgentOperationMapper operations;
    private final AgentOperationService service;
    private final AgentCatalog catalog;
    private final TransactionTemplate tx;

    /** 仅跨租户扫描定位符，领取和执行阶段使用该操作自身租户。 */
    @Scheduled(fixedDelayString = "${forge.ai.agent.command-poll-ms:3000}", initialDelayString = "${forge.ai.agent.command-poll-ms:3000}")
    public void recover() {
        for (var item : operations.findReady()) {
            Long previous = TenantContextHolder.getTenantId();
            boolean ignored = TenantContextHolder.isIgnore();
            try {
                TenantContextHolder.setTenantId(item.getTenantId());
                TenantContextHolder.setIgnore(false);
                process(item.getRunId());
            } catch (RuntimeException e) {
                log.error("Agent 命令恢复失败 runId={}", item.getRunId(), e);
            } finally {
                TenantContextHolder.setTenantId(previous);
                TenantContextHolder.setIgnore(ignored);
            }
        }
    }

    /** 重复投递在 READY 行锁处收敛。事务中断会同时回滚业务数据与执行标记。 */
    void process(long id) {
        try {
            tx.executeWithoutResult(status -> {
                // 与紧急撤回保持一致的加锁顺序，先锁版本与授权，再锁写命令。失败处理只锁命令。
                service.validateCommandSkills(id);
                var op = lockReady(id);
                if (op == null) { return; }
                var local = service.handler(op.getSource());
                String summary;
                if (local != null) {
                    // 此类本地写入复用持久化审批队列，绝不重新请求模型生成命令或替换接收人。
                    summary = local.execute(op);
                } else {
                    var definition = catalog.find(op.getAgentCode());
                    if (!(definition instanceof ApprovedAgent<?, ?, ?> agent) || agent.commandVersion() != op.getCommandVersion()
                            || !agent.spec().source().equals(op.getSource()) || !agent.spec().resourceType().equals(op.getResourceType())) {
                        throw new BusinessException("业务能力已移除或版本已变化");
                    }
                    summary = execute(agent, op);
                }
                if (summary == null || summary.isBlank()) {
                    throw new IllegalStateException("业务命令缺少执行确认摘要");
                }
                if (operations.update(null, new LambdaUpdateWrapper<AiAgentOperation>()
                        .eq(AiAgentOperation::getRunId, id).eq(AiAgentOperation::getStatus, "READY")
                        .set(AiAgentOperation::getStatus, "DONE")) != 1) {
                    throw new BusinessException(409, "命令状态已变化");
                }
                service.transition(id, AiAgentRun.STATUS_RUNNING, AiAgentRun.STATUS_SUCCEEDED, null, summary);
            });
        } catch (RuntimeException failure) {
            // 上一事务已经回滚，重新获取行锁，避免覆盖另一节点已经提交的成功结果。
            tx.executeWithoutResult(status -> {
                var op = lockReady(id);
                if (op == null) { return; }
                int attempts = op.getAttempts() + 1;
                var update = new LambdaUpdateWrapper<AiAgentOperation>().eq(AiAgentOperation::getRunId, id)
                        .set(AiAgentOperation::getAttempts, attempts);
                if (failure instanceof BusinessException || attempts >= 5) {
                    update.set(AiAgentOperation::getStatus, "FAILED");
                    service.transition(id, AiAgentRun.STATUS_RUNNING, AiAgentRun.STATUS_FAILED,
                            failure instanceof BusinessException ? failure.getMessage() : "业务命令执行失败", null);
                } else {
                    update.setSql("next_attempt = TIMESTAMPADD(SECOND, {0}, CURRENT_TIMESTAMP)", 5 * attempts);
                }
                operations.update(null, update);
            });
            log.warn("Agent 命令执行未完成 runId={} errorType={}", id, failure.getClass().getSimpleName());
        }
    }

    private AiAgentOperation lockReady(long id) {
        return operations.selectOne(new LambdaQueryWrapper<AiAgentOperation>()
                .eq(AiAgentOperation::getRunId, id).eq(AiAgentOperation::getStatus, "READY")
                .apply("next_attempt <= CURRENT_TIMESTAMP").last("FOR UPDATE"));
    }

    private <C> String execute(ApprovedAgent<?, ?, C> agent, AiAgentOperation op) {
        var scope = new ToolExecutionContext(op.getRequesterId(), op.getTenantId(), op.getSource(),
                op.getResourceType(), op.getResourceId());
        return agent.execute(op.getRunId(), AgentJson.readCommand(op.getCommandJson(), agent.commandType()), scope, op.getApproverId());
    }
}
