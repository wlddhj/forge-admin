package com.forge.modules.ai.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.kernel.AgentApprovalPreview;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Decision;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Review;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.State;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 在原有待办事务前增加对话归属、可见范围与本轮确认版本校验。没有第二条审批执行路径。 */
@Service
@RequiredArgsConstructor
public class AgentChatApprovalService {
    private final AiAgentRunService runs;
    private final AiAgentTodoMapper todos;
    private final AgentApprovalPreview preview;
    private final AssistantToolAccess identities;

    /** 只读预览最近一次暂停。仅有对话查询权限时不加载检查点，不返回参数和审批凭据。 */
    public Review review(Long runId) {
        return current(runId, false);
    }

    /** 只办理用户刚刚核对的待办。跨页并发由原待办 CAS 和同一事务的恢复队列兜底。 */
    @Transactional(rollbackFor = Exception.class)
    public State decide(Long runId, Decision decision) {
        if (!allowed(decision.approved())) throw new BusinessException(403, "缺少待办办理权限");
        var review = current(runId, true);
        if (AiAgentTodo.STATUS_PENDING.equals(review.todo().status()) && review.version() == null) {
            throw new BusinessException(403, "当前已无此待办的办理权限");
        }
        if (!review.todo().todoId().equals(decision.todoId().toString())
                || !AiAgentTodo.STATUS_PENDING.equals(review.todo().status())
                || !decision.version().equals(review.version())) {
            throw new BusinessException(409, "审批请求已变化，请刷新后重新核对");
        }
        if (decision.approved() ? !review.canApprove() : !review.canReject()) {
            throw new BusinessException(409, "当前无法核对全部调用，请刷新后重新核对");
        }
        // 复用人工待办的权限复核、条件更新与提交后唤醒机制，不在请求线程直接调用工具或模型。
        runs.handleTodo(decision.todoId(), decision.approved(), decision.comment());
        return new State(runId.toString(), review.todo().todoId(),
                decision.approved() ? AiAgentTodo.STATUS_APPROVED : AiAgentTodo.STATUS_REJECTED);
    }

    private Review current(Long runId, boolean lock) {
        var run = runs.requireOwnedChatRun(runId);
        // 不接受用户指定任意待办，也不能将候选人业务命令、BOT 或调度任务转成个人审批。
        var todo = todos.selectOne(forRun(run).orderByDesc(AiAgentTodo::getId).last("LIMIT 1"));
        if (lock && todo != null) {
            // 只锁定目标主键。租户 SQL 解析器会将同时使用排序与行锁的 SQL 重排为无效语法。
            todo = todos.selectOne(forRun(run).eq(AiAgentTodo::getId, todo.getId()).last("FOR UPDATE"));
        }
        if (todo == null || todo.getApproverIds() != null) throw new BusinessException(404, "审批请求不存在");
        var state = new State(runId.toString(), todo.getId().toString(), todo.getStatus());
        boolean approve = allowed(true);
        boolean reject = allowed(false);
        if (!AiAgentTodo.STATUS_PENDING.equals(todo.getStatus()) || !AiAgentRun.STATUS_WAITING_APPROVAL.equals(run.getStatus())
                || (!approve && !reject)) {
            return new Review(state, null, false, false, false, false, List.of());
        }

        // 登录态与账户当前权限取交集，即使跨节点的会话权限缓存尚未失效，也不能沿用已撤销的审批权。
        var caller = ToolExecutionContext.of(run.getUserId(), TenantContextHolder.getTenantId());
        String scope = todo.getApprovalScope();
        return identities.asChatApprover(caller, () -> {
            boolean canApprove = approve && allowed(true) && AssistantAccess.has("ai:agent:run");
            boolean canReject = reject && allowed(false);
            if (!canApprove && !canReject) return new Review(state, null, false, false, false, false, List.of());
            var batch = AssistantAccess.has("ai:agent:run") ? preview.read(run, caller, scope)
                    : new AgentApprovalPreview.Batch(List.of(), List.of());
            return reviewed(run, state, scope, batch, canApprove, canReject);
        });
    }

    private Review reviewed(AiAgentRun run, State state, String scope, AgentApprovalPreview.Batch batch,
                            boolean approve, boolean reject) {
        // 版本只用于检测变化，实际身份和权限每次重查。内部检查点编号与首次审批指纹都不传给前端。
        String version = DigestUtil.sha256Hex(AgentJson.write(List.of(String.valueOf(run.getTenantId()),
                run.getUserId(), state, String.valueOf(scope), batch)));
        return new Review(state, version, approve && !batch.calls().isEmpty(), reject,
                scope != null, batch.calls().isEmpty(), batch.calls());
    }

    private LambdaQueryWrapper<AiAgentTodo> forRun(AiAgentRun run) {
        return new LambdaQueryWrapper<AiAgentTodo>()
                .select(AiAgentTodo::getId, AiAgentTodo::getStatus, AiAgentTodo::getApprovalScope, AiAgentTodo::getApproverIds)
                .eq(AiAgentTodo::getRunId, run.getId())
                .eq(run.getTenantId() != null, AiAgentTodo::getTenantId, run.getTenantId());
    }

    private boolean allowed(boolean approved) {
        return AssistantAccess.has(approved ? "ai:agent:approve" : "ai:agent:reject");
    }
}
