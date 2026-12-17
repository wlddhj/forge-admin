package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.entity.AiAgentApprovalResume;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** 审批事务落队列，恢复节点通过租约和短事务保护检查点及最终状态。 */
@Component
public class AgentApprovalQueue {
    private static final String QUEUED = "QUEUED";
    private static final String RUNNING = "RUNNING";
    private static final long LEASE_SECONDS = 60;

    private final AiAgentApprovalResumeMapper resumes;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    public AgentApprovalQueue(AiAgentApprovalResumeMapper resumes, ApplicationEventPublisher events,
                              PlatformTransactionManager manager) {
        this.resumes = resumes;
        this.events = events;
        this.tx = new TransactionTemplate(manager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 仅用于唤醒恢复节点。审批决定的权威来源始终是同事务写入的队列记录。 */
    public record ApprovalCommitted(Long todoId, Long tenantId) {}

    /** 与待办状态及运行状态一同提交。业务命令审批沿用自己的队列。 */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void enqueue(AiAgentRun run, Long todoId, boolean approved) {
        var job = new AiAgentApprovalResume();
        job.setTodoId(todoId);
        job.setRunId(run.getId());
        job.setTenantId(run.getTenantId());
        job.setApproved(approved);
        job.setStatus(QUEUED);
        resumes.insert(job);
        events.publishEvent(new ApprovalCommitted(job.getTodoId(), job.getTenantId()));
    }

    /** 扫描新任务和过期租约，返回定位符供工作线程抢占。 */
    public List<AiAgentApprovalResume> findRunnable() { return resumes.findRunnable(); }

    /** 多节点或重复投递只有一个执行者能领取，领取后携带租约令牌执行。 */
    public Lease claim(Long todoId, Long tenantId) {
        return withTenant(tenantId, () -> {
            String token = UUID.randomUUID().toString();
            var update = new LambdaUpdateWrapper<AiAgentApprovalResume>().eq(AiAgentApprovalResume::getTodoId, todoId)
                    .eq(AiAgentApprovalResume::getTenantId, tenantId)
                    .and(state -> state.eq(AiAgentApprovalResume::getStatus, QUEUED).or(old -> old
                            .eq(AiAgentApprovalResume::getStatus, RUNNING).apply("lease_expire_time <= CURRENT_TIMESTAMP")))
                    .set(AiAgentApprovalResume::getStatus, RUNNING).set(AiAgentApprovalResume::getLeaseToken, token)
                    .set(AiAgentApprovalResume::getLeaseExpireTime, nextLease()).setSql("attempts = attempts + 1");
            if (resumes.update(null, update) != 1) return null;
            var claimed = resumes.selectById(todoId);
            return claimed != null && token.equals(claimed.getLeaseToken()) ? new Lease(claimed) : null;
        });
    }

    /** 恢复执行权。持锁事务只进行数据库读写，模型与外部工具在事务外执行。 */
    public final class Lease {
        private final AiAgentApprovalResume job;

        private Lease(AiAgentApprovalResume job) { this.job = job; }

        public Long todoId() { return job.getTodoId(); }
        public Long runId() { return job.getRunId(); }
        public Long tenantId() { return job.getTenantId(); }
        public boolean approved() { return Boolean.TRUE.equals(job.getApproved()); }
        public boolean legacyUnverified() { return Boolean.TRUE.equals(job.getLegacyUnverified()); }
        public int attempts() { return job.getAttempts(); }

        /** 给正在执行且尚未失效的工作续租，过期令牌不得复活。 */
        public void heartbeat() {
            withTenant(tenantId(), () -> tx.execute(status -> {
                int changed = resumes.update(null, new LambdaUpdateWrapper<AiAgentApprovalResume>()
                        .eq(AiAgentApprovalResume::getTodoId, todoId()).eq(AiAgentApprovalResume::getTenantId, tenantId())
                        .eq(AiAgentApprovalResume::getLeaseToken, job.getLeaseToken()).apply("lease_expire_time > CURRENT_TIMESTAMP")
                        .set(AiAgentApprovalResume::getLeaseExpireTime, nextLease()));
                if (changed == 1) resumes.markHeartbeat(runId(), tenantId());
                return null;
            }));
        }

        /** 校验执行权后在同一短事务内写检查点或工具凭据。 */
        public <T> T guard(Supplier<T> persist) {
            return withTenant(tenantId(), () -> tx.execute(status -> {
                var owned = resumes.selectOne(new LambdaQueryWrapper<AiAgentApprovalResume>()
                        .select(AiAgentApprovalResume::getTodoId).eq(AiAgentApprovalResume::getTodoId, todoId())
                        .eq(AiAgentApprovalResume::getTenantId, tenantId())
                        .eq(AiAgentApprovalResume::getLeaseToken, job.getLeaseToken())
                        .apply("lease_expire_time > CURRENT_TIMESTAMP").last("FOR UPDATE"));
                if (owned == null) throw new LeaseLost();
                return persist.get();
            }));
        }

        /** 更新运行或新待办后同事务移除旧恢复记录，防止跨到下一次独立审批。 */
        public <T> T complete(Supplier<T> persist) {
            return guard(() -> {
                T result = persist.get();
                resumes.deleteById(todoId());
                return result;
            });
        }
    }

    /** 租约过期或被其他节点接管，旧工作线程必须停止落库。 */
    public static final class LeaseLost extends RuntimeException {}

    private static LocalDateTime nextLease() { return LocalDateTime.now().plusSeconds(LEASE_SECONDS); }

    /** 将恢复阶段的事务和查询绑定到队列自己的租户，执行后还原线程原上下文。 */
    public static <T> T withTenant(Long tenantId, Supplier<T> action) {
        Long previousTenant = TenantContextHolder.getTenantId();
        boolean previousIgnore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(false);
            return action.get();
        } finally {
            TenantContextHolder.setTenantId(previousTenant);
            TenantContextHolder.setIgnore(previousIgnore);
        }
    }
}
