package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** 首次图运行的存活检测、状态收尾与首次审批待办的事务边界。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentRunLifecycle {
    private static final String INTERRUPTED = "服务中断，Agent 运行未完成，请重新发起";
    private static final int STALE_OFFSET_SECONDS = -120;
    private final AiAgentRunMapper runs;
    private final AiAgentTodoMapper todos;
    private final TransactionTemplate transaction;
    private final Map<Long, Identity> live = new ConcurrentHashMap<>();

    /** 锁定平台技能发布行和插入运行在同一事务内完成，避免停用时漏掉刚启动的运行。 */
    void insertWithSkills(AiAgentRun run, Runnable capture) {
        transaction.executeWithoutResult(status -> {
            capture.run();
            runs.insert(run);
        });
    }

    void started(AiAgentRun run) {
        Long tenantId = run.getTenantId() == null ? TenantContextHolder.getTenantId() : run.getTenantId();
        live.put(run.getId(), new Identity(tenantId));
    }

    void stopped(AiAgentRun run) {
        live.remove(run.getId());
    }

    /** 图节点可能在另一线程启动。只写固定类别和数字序号，审批恢复还需校验租约，绝不记录模型、工具名或参数。 */
    void step(Long tenant, long runId, AgentEvents.AgentEvent event, AgentApprovalQueue.Lease lease) {
        boolean tool = event.type() == AgentEvents.Type.TOOL_CALL;
        if (!tool && event.type() != AgentEvents.Type.STEP_START) return;
        String kind = tool ? "工具调用" : switch (String.valueOf(event.node())) {
            case "multimodal" -> "多模态处理";
            case "supervisor" -> "调度决策";
            case "expert_pool", "expert_decide" -> "专家协作";
            case "summary" -> "总结回答";
            default -> "模型调用";
        };
        String stage = event.payload() != null && event.payload().get("seq") instanceof Number seq
                ? "第 " + seq.intValue() + " 步 · " + kind : kind;
        Supplier<Integer> save = () -> runs.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, runId).eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING)
                .setSql("current_step = {0}", stage));
        try {
            if (lease == null) AgentApprovalQueue.withTenant(tenant, save);
            else lease.guard(save);
        } catch (DataAccessException failure) {
            // 瞬时观测失败不能改变模型的执行结论。最终步骤仍由 StepRecorder 写入。
            log.warn("记录运行步骤进度失败 runId={}", runId);
        }
    }

    /** 先推进运行状态再插入待办，插入失败时状态一并回滚。通知由调用者在提交后发送。 */
    public void pause(AiAgentRun run, AiAgentTodo todo) {
        transaction.executeWithoutResult(tx -> {
            if (update(run, AiAgentRun.STATUS_WAITING_APPROVAL, null) != 1) {
                throw new BusinessException(409, "Agent 运行状态已变化");
            }
            if (todos.insert(todo) != 1) throw new IllegalStateException("未能记录首次审批待办");
        });
        run.setStatus(AiAgentRun.STATUS_WAITING_APPROVAL);
        run.setErrorMsg(null);
    }

    /** 已被补扫收尾的运行保留数据库中的状态，旧执行者不能覆盖。 */
    public AiAgentRun finish(AiAgentRun run, String status, String error) {
        if (update(run, status, error) != 1) {
            var stored = runs.selectById(run.getId());
            if (stored == null) throw new BusinessException(404, "Agent 运行记录不存在");
            return stored;
        }
        run.setStatus(status);
        run.setErrorMsg(error);
        run.setEndTime(LocalDateTime.now());
        return run;
    }

    private int update(AiAgentRun run, String status, String error) {
        return runs.update(null, new LambdaUpdateWrapper<AiAgentRun>().eq(AiAgentRun::getId, run.getId())
                .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING).set(AiAgentRun::getStatus, status)
                .set(AiAgentRun::getErrorMsg, error).set(AiAgentRun::getFailureCode, run.getFailureCode())
                .set(AiAgentRun::getLastNode, run.getLastNode()).setSql("current_step = NULL")
                .set(AiAgentRun::getFinalAnswer, run.getFinalAnswer())
                .set(AiAgentRun::getEndTime, AiAgentRun.STATUS_WAITING_APPROVAL.equals(status) ? null : LocalDateTime.now()));
    }

    /** 活跃图运行定期更新时间。审批恢复和已批准的业务命令由各自的持久化队列管理。 */
    @Scheduled(fixedDelay = 10_000, scheduler = "agentLeaseScheduler")
    public void heartbeat() {
        live.forEach((id, identity) -> AgentApprovalQueue.withTenant(identity.tenantId(), () ->
                runs.update(null, new LambdaUpdateWrapper<AiAgentRun>().eq(AiAgentRun::getId, id)
                        .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING).setSql("update_time = CURRENT_TIMESTAMP, heartbeat_time = CURRENT_TIMESTAMP"))));
    }

    /** 结束长时间没有所属执行者或恢复队列的运行。过期检查和更新同时在数据库中重验。 */
    @Scheduled(fixedDelay = 30_000, initialDelay = 10_000, scheduler = "agentLeaseScheduler")
    public void closeAbandoned() {
        for (var run : runs.findAbandoned(STALE_OFFSET_SECONDS)) {
            AgentApprovalQueue.withTenant(run.getTenantId(), () -> transaction.execute(tx -> {
                if (runs.failAbandoned(run.getId(), run.getTenantId(), STALE_OFFSET_SECONDS, INTERRUPTED) == 1) {
                    // 兼容旧版先写待办后退出留下的孤立待确认项。
                    todos.update(null, new LambdaUpdateWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, run.getId())
                            .eq(AiAgentTodo::getStatus, AiAgentTodo.STATUS_PENDING)
                            .set(AiAgentTodo::getStatus, AiAgentTodo.STATUS_REJECTED)
                            .set(AiAgentTodo::getHandleComment, INTERRUPTED).set(AiAgentTodo::getHandleTime, LocalDateTime.now()));
                }
                return null;
            }));
        }
    }

    private record Identity(Long tenantId) {}
}
