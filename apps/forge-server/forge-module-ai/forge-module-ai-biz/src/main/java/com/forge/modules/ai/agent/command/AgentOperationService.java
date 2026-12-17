package com.forge.modules.ai.agent.command;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.entity.AiAgentOperation;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/** 将已校验的业务提议冻结为一项待办。审批结果与持久化执行任务共用事务。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AgentOperationService {
    private final AiAgentOperationMapper operations;
    private final AiAgentRunMapper runs;
    private final AiAgentTodoMapper todos;
    private final AgentSkillCatalog skills;
    private final ObjectMapper json;
    private final List<LocalCommand> localCommands;

    /** 无需再次调用模型的业务命令。候选人之外，还要在决定和后台执行两处核对具体授权。 */
    public interface LocalCommand {
        /** 固定业务来源，必须与持久化命令的 source 一致。 */
        String source();
        /** 在原审批事务中校验候选人、权限和当前命令，拒绝时不得执行业务写入。 */
        void checkDecision(AiAgentOperation operation, long actor, boolean approved);
        /** 在命令行锁和事务内完成本地写入，返回仅供运行历史显示的安全摘要。 */
        String execute(AiAgentOperation operation);
    }

    /** 未匹配的来源仍须按原 ApprovedAgent 的编码、来源、类型和版本校验。 */
    LocalCommand handler(String source) {
        return localCommands.stream().filter(handler -> handler.source().equals(source)).findFirst().orElse(null);
    }

    /** 仅在后台写入事务内按运行快照核验，不采纳审批期间重新选择的技能。 */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void validateCommandSkills(long runId) {
        var run = runs.selectOne(new LambdaQueryWrapper<AiAgentRun>()
                .select(AiAgentRun::getExecutionProfile, AiAgentRun::getId)
                .eq(AiAgentRun::getId, runId).eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING));
        if (run == null) throw new BusinessException("业务命令没有可继续执行的运行");
        skills.validateForCommand(run.getExecutionProfile(), json);
    }

    /** 有变更时在同一事务内创建命令和待办并返回 true。业务确认无需变更时返回 false。 */
    @Transactional(rollbackFor = Exception.class)
    public <I, R, C> boolean propose(AiAgentRun run, ToolExecutionContext scope, ApprovedAgent<I, R, C> agent,
                                   I input, R answer) {
        var change = agent.propose(input, answer, scope);
        if (change.isEmpty()) {
            return false;
        }
        var proposal = change.orElseThrow();
        var op = new AiAgentOperation();
        op.setRunId(run.getId());
        // 单租户模式沿用运行记录由数据库填充的 tenant_id。
        op.setTenantId(scope.tenantId() == null ? runs.selectById(run.getId()).getTenantId() : scope.tenantId());
        op.setAgentCode(agent.spec().code());
        op.setCommandVersion(agent.commandVersion());
        op.setSource(scope.source());
        op.setResourceType(scope.resourceType());
        op.setResourceId(scope.resourceId());
        op.setRequesterId(scope.userId());
        String payload = AgentJson.write(proposal.command());
        // 待办对外可见前确认快照能以同一版本还原。
        AgentJson.readCommand(payload, agent.commandType());
        op.setCommandJson(payload);
        op.setStatus("WAITING");
        createPending(run, op, agent.spec().name(), proposal.detail(), proposal.approvers());
        return true;
    }

    /** 在调用方事务中同时冻结命令、候选人和运行状态，业务侧不能单独生成可执行的 READY 记录。 */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void createPending(AiAgentRun run, AiAgentOperation op, String title, String detail, Set<Long> candidates) {
        if (!run.getId().equals(op.getRunId()) || candidates.isEmpty() || !"WAITING".equals(op.getStatus())) {
            throw new BusinessException("审批命令与运行或候选人不匹配");
        }
        operations.insert(op);
        var todo = new AiAgentTodo();
        todo.setRunId(run.getId());
        todo.setTenantId(op.getTenantId());
        todo.setStatus(AiAgentTodo.STATUS_PENDING);
        todo.setTitle(title);
        todo.setContent(detail);
        todo.setApproverIds(AgentJson.write(candidates));
        todos.insert(todo);
        transition(run.getId(), AiAgentRun.STATUS_RUNNING, AiAgentRun.STATUS_WAITING_APPROVAL, null, null);
    }

    /** 随待办的条件更新一起提交。READY 本身即恢复任务，进程重启后仍可领取。 */
    @Transactional(rollbackFor = Exception.class)
    public void decide(AiAgentRun run, long approverId, boolean approved) {
        var operation = operations.selectById(run.getId());
        if (operation == null) throw new BusinessException(409, "审批命令不存在");
        var local = handler(operation.getSource());
        if (local != null) local.checkDecision(operation, approverId, approved);
        int changed = operations.update(null, new LambdaUpdateWrapper<AiAgentOperation>()
                .eq(AiAgentOperation::getRunId, run.getId()).eq(AiAgentOperation::getStatus, "WAITING")
                .set(AiAgentOperation::getStatus, approved ? "READY" : "REJECTED")
                .set(AiAgentOperation::getApproverId, approverId));
        if (changed != 1) { throw new BusinessException(409, "业务命令已处理或不存在"); }
        String status = approved ? AiAgentRun.STATUS_RUNNING : AiAgentRun.STATUS_CANCELLED;
        transition(run.getId(), AiAgentRun.STATUS_WAITING_APPROVAL, status, null, null);
        run.setStatus(status);
    }

    /** 仅从预期前态推进，同时写入本次安全摘要或失败原因。找不到关联运行时回滚命令修改。 */
    void transition(long runId, String before, String after, String error, String summary) {
        boolean terminal = !AiAgentRun.STATUS_RUNNING.equals(after) && !AiAgentRun.STATUS_WAITING_APPROVAL.equals(after);
        int count = runs.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, runId).eq(AiAgentRun::getStatus, before)
                .set(AiAgentRun::getStatus, after)
                .set(AiAgentRun::getFinalAnswer, summary)
                .set(AiAgentRun::getErrorMsg, error == null || error.length() <= 500 ? error : error.substring(0, 500))
                .set(AiAgentRun::getEndTime, terminal ? LocalDateTime.now() : null));
        if (count != 1) { throw new BusinessException(409, "运行状态已变化"); }
        // 待办、命令和业务写入都提交后再打印状态，事务回滚不会留下已审批或已执行的成功日志。
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    log.info("Agent 审批命令状态变更 runId={} fromStatus={} status={}", runId, before, after);
                }
            });
        }
    }
}
