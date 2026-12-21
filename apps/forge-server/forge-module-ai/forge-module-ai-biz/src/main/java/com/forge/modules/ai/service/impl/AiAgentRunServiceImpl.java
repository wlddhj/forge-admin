package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.AgentChatProgress;
import com.forge.modules.ai.agent.bot.BotReportDelivery;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.service.AiAgentRunService;
import com.forge.modules.ai.service.AiPersonalAccess;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiAgentRunServiceImpl implements AiAgentRunService {

    private final AiAgentRunMapper runMapper;
    private final AiAgentRunStepMapper runStepMapper;
    private final AiAgentTodoMapper todoMapper;
    private final com.forge.modules.ai.mapper.AiAgentTeamMapper teamMapper;
    private final com.forge.modules.ai.service.AiChatService aiChatService;
    private final AgentApprovalQueue approvals;
    private final AgentOperationService commands;
    private final TenantProperties tenants;
    private final JobAccess jobAccess;

    /** 业务待办只在当前租户内授权，平台的跨租户视图不能替代候选人身份。 */
    private Long approvalUser() {
        Long userId = SecurityHelper.getCurrentUserId();
        if (userId == null || Boolean.TRUE.equals(tenants.getEnable())
                && (TenantContextHolder.getTenantId() == null || TenantContextHolder.isIgnore())) {
            throw new BusinessException(403, "请在有效租户内办理 Agent 待办");
        }
        return userId;
    }

    private boolean hasAuthority(String code) {
        var auth = SecurityHelper.getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> code.equals(a.getAuthority()));
    }

    @Override
    public Map<String, Object> pageRuns(Long agentId, String status, String triggerType, Long conversationId,
                                         int pageNum, int pageSize) {
        LambdaQueryWrapper<AiAgentRun> wrapper = new LambdaQueryWrapper<>();
        // 运行记录含个人指令和工具入出参。任务明细可按编号单独授权，不扩大个人列表。
        if (!AiPersonalAccess.hasLegacyAccess()) {
            wrapper.eq(AiAgentRun::getUserId, AiPersonalAccess.requireUserId());
        }
        wrapper.eq(agentId != null, AiAgentRun::getAgentId, agentId);
        wrapper.eq(status != null && !status.isBlank(), AiAgentRun::getStatus, status);
        wrapper.eq(triggerType != null && !triggerType.isBlank(), AiAgentRun::getTriggerType, triggerType);
        wrapper.eq(conversationId != null, AiAgentRun::getConversationId, conversationId);
        wrapper.orderByDesc(AiAgentRun::getId);
        Page<AiAgentRun> page = runMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        fillTeamNames(page.getRecords());
        if ("CONVERSATION".equals(triggerType) && conversationId != null) fillChatState(page.getRecords());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", page.getRecords());
        result.put("total", page.getTotal());
        return result;
    }

    /** 团队运行的 run 填充 teamName（列表展示「团队：xxx」） */
    private void fillTeamNames(List<AiAgentRun> runs) {
        List<Long> teamIds = runs.stream()
                .map(AiAgentRun::getTeamId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (teamIds.isEmpty()) {
            return;
        }
        Map<Long, String> teamNames = teamMapper.selectBatchIds(teamIds).stream()
                .collect(java.util.stream.Collectors.toMap(
                        com.forge.modules.ai.entity.AiAgentTeam::getId,
                        com.forge.modules.ai.entity.AiAgentTeam::getTeamName));
        runs.forEach(run -> {
            if (run.getTeamId() != null) {
                run.setTeamName(teamNames.getOrDefault(run.getTeamId(), "未知团队"));
            }
        });
    }

    @Override
    public List<com.forge.modules.ai.dto.response.AgentConversationResponse> listConversations() {
        return runMapper.selectAgentConversations(SecurityHelper.getCurrentUserId());
    }

    @Override
    @Transactional
    public void deleteConversation(Long conversationId) {
        Long userId = SecurityHelper.getCurrentUserId();
        LambdaQueryWrapper<AiAgentRun> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AiAgentRun::getConversationId, conversationId)
                .eq(AiAgentRun::getUserId, userId)
                .eq(AiAgentRun::getTriggerType, "CONVERSATION");
        long count = runMapper.selectCount(wrapper);
        if (count == 0) {
            throw new BusinessException("Agent 会话不存在或无权删除");
        }
        runMapper.delete(wrapper);
        aiChatService.deleteConversation(conversationId);
    }

    @Override
    public List<AiAgentRunStep> getSteps(Long runId) {
        // 步骤含工具调用入参/出参（可含 SQL 查询结果）：随运行记录一并做归属校验
        var run = requireReadableRun(runId);
        var steps = runStepMapper.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                .eq(AiAgentRunStep::getRunId, runId)
                .eq(run.getTenantId() != null, AiAgentRunStep::getTenantId, run.getTenantId())
                .orderByAsc(AiAgentRunStep::getId));
        // 任务中心也可按运行权限回看团队调度。复用已授权步骤，不用定时任务权限访问个人对话接口。
        if (run.getTeamId() != null) {
            steps.forEach(step -> step.setTeamProgress(AgentChatProgress.archived(step)));
        }
        return steps;
    }

    @Override
    public AiAgentRun requireOwnedChatRun(Long runId) {
        // 个人卡片仅允许调用人读取，管理身份、定时任务执行授权和审计权限不能扩大到他人对话。
        Long owner = AiPersonalAccess.requireUserId();
        Long tenant = TenantContextHolder.getTenantId();
        if (TenantContextHolder.isIgnore() || tenant == null && Boolean.TRUE.equals(tenants.getEnable())) {
            throw new BusinessException(404, "运行记录不存在");
        }
        var run = runMapper.selectById(runId);
        if (run == null || !owner.equals(run.getUserId()) || !"CONVERSATION".equals(run.getTriggerType())
                || tenant != null && !tenant.equals(run.getTenantId())) {
            throw new BusinessException(404, "运行记录不存在");
        }
        if (AiAgentRun.STATUS_SUCCEEDED.equals(run.getStatus()) || AiAgentRun.STATUS_FAILED.equals(run.getStatus())) {
            // 来源查询会自行读取全部工具步骤，避免为同一次读取重复查失败分类。
            fillChatApprovals(List.of(run));
        }
        return run;
    }

    @Override
    public List<AgentProgressFrame> getChatProgress(Long runId) {
        var run = requireOwnedChatRun(runId);
        return runStepMapper.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                        .eq(AiAgentRunStep::getRunId, runId)
                        .eq(run.getTenantId() != null, AiAgentRunStep::getTenantId, run.getTenantId())
                        .gt(AiAgentRunStep::getSeq, 0)
                        .orderByAsc(AiAgentRunStep::getSeq, AiAgentRunStep::getId))
                .stream().map(AgentChatProgress::archived).toList();
    }

    @Override
    public AiAgentRun getRun(Long id) {
        AiAgentRun run = requireReadableRun(id);
        fillTeamNames(List.of(run));
        fillChatState(List.of(run));
        return run;
    }

    /** 同一运行可多次暂停。批量查询最后一张通用待办，历史和轮询均不读取参数、意见或指派的业务待办。 */
    private Map<Long, AiAgentRun> fillChatApprovals(List<AiAgentRun> runs) {
        Long actor = SecurityHelper.getCurrentUserId();
        Long tenant = TenantContextHolder.getTenantId();
        if (actor == null || actor <= 0 || TenantContextHolder.isIgnore()
                || tenant == null && Boolean.TRUE.equals(tenants.getEnable())) return Map.of();
        var own = runs.stream().filter(run -> "CONVERSATION".equals(run.getTriggerType())
                        && actor.equals(run.getUserId()) && (tenant == null || tenant.equals(run.getTenantId())))
                .collect(Collectors.toMap(AiAgentRun::getId, Function.identity()));
        if (own.isEmpty()) return own;
        var rows = todoMapper.selectList(new LambdaQueryWrapper<AiAgentTodo>()
                .select(AiAgentTodo::getId, AiAgentTodo::getRunId, AiAgentTodo::getStatus)
                .eq(tenant != null, AiAgentTodo::getTenantId, tenant)
                .in(AiAgentTodo::getRunId, own.keySet()).isNull(AiAgentTodo::getApproverIds)
                .orderByDesc(AiAgentTodo::getId));
        for (var todo : rows) {
            var target = own.get(todo.getRunId());
            if (target.getChatApproval() == null) {
                target.setChatApproval(new ChatApprovalDtos.State(target.getId().toString(), todo.getId().toString(), todo.getStatus()));
            }
        }
        return own;
    }

    private void fillChatState(List<AiAgentRun> runs) {
        var own = fillChatApprovals(runs);
        var tenant = TenantContextHolder.getTenantId();
        // 历史会话一次读取所有失败步骤的状态列。不能按 finalAnswer 是否存在判断查询是否成功。
        var ended = own.values().stream().filter(run -> AiAgentRun.STATUS_SUCCEEDED.equals(run.getStatus())
                || AiAgentRun.STATUS_FAILED.equals(run.getStatus())).map(AiAgentRun::getId).toList();
        if (ended.isEmpty()) return;
        var failures = runStepMapper.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                .select(AiAgentRunStep::getRunId, AiAgentRunStep::getStatus, AiAgentRunStep::getStepType,
                        AiAgentRunStep::getErrorMsg)
                .eq(tenant != null, AiAgentRunStep::getTenantId, tenant)
                .in(AiAgentRunStep::getRunId, ended).eq(AiAgentRunStep::getStepType, "TOOL")
                .eq(AiAgentRunStep::getStatus, "FAILED")).stream().collect(Collectors.groupingBy(AiAgentRunStep::getRunId));
        for (Long id : ended) {
            var target = own.get(id);
            target.setChatIssue(AgentChatIssue.resolve(target, failures.getOrDefault(id, List.of())));
        }
    }

    /**
     * 个人运行沿用本人和历史类型 1 的归属规则。任务固定使用 userId 0，必须通过执行流水验证发起人
     * 或当前租户的管理身份。平台用户不能据此读取他人的对话、业务运行或 BOT 记录。
     */
    private AiAgentRun requireReadableRun(Long runId) {
        var run = runMapper.selectById(runId);
        if (run != null) {
            if (AiPersonalAccess.canAccess(run.getUserId())) return run;
            if (hasAuthority("ai:agent:query") && jobAccess.canReadRun(run)) return run;
        }
        throw new BusinessException(404, "运行记录不存在");
    }

    @Override
    public Map<String, Object> pageTodos(String status, int pageNum, int pageSize, boolean assignedOnly, Long todoId) {
        var filter = todoFilter(status, assignedOnly).eq(todoId != null, AiAgentTodo::getId, todoId);
        Page<AiAgentTodo> page = todoMapper.selectPage(new Page<>(pageNum, pageSize), filter);
        // 只投影候选人已获授权的业务运行状态。审批通过与业务成功可发生在不同时间。
        var assigned = page.getRecords().stream().filter(todo -> todo.getApproverIds() != null).toList();
        if (!assigned.isEmpty()) {
            var ids = assigned.stream().map(AiAgentTodo::getRunId).distinct().toList();
            var states = runMapper.selectList(new LambdaQueryWrapper<AiAgentRun>()
                    .select(AiAgentRun::getId, AiAgentRun::getStatus, AiAgentRun::getErrorMsg, AiAgentRun::getLastNode)
                    .in(AiAgentRun::getId, ids).eq(AiAgentRun::getTriggerType, "BUSINESS")).stream()
                    .collect(Collectors.toMap(AiAgentRun::getId, Function.identity()));
            for (var todo : assigned) {
                var state = states.get(todo.getRunId());
                if (state != null) {
                    todo.setBotReport(BotReportDelivery.SOURCE.equals(state.getLastNode()));
                    todo.setRunStatus(state.getStatus());
                    todo.setRunError(state.getErrorMsg());
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", page.getRecords());
        result.put("total", page.getTotal());
        return result;
    }

    @Override
    public Page<AiAgentTodo> pageMyPendingTodoSummaries(int limit) {
        var filter = todoFilter(AiAgentTodo.STATUS_PENDING, true)
                .select(AiAgentTodo::getId, AiAgentTodo::getTitle, AiAgentTodo::getCreateTime);
        return todoMapper.selectPage(new Page<>(1, limit), filter);
    }

    /** 管理页和助手查询共用当前租户、候选人及状态条件。 */
    private LambdaQueryWrapper<AiAgentTodo> todoFilter(String status, boolean assignedOnly) {
        Long user = approvalUser();
        boolean includeLegacy = !assignedOnly && (hasAuthority("ai:agent:approve") || hasAuthority("ai:agent:reject"));
        return new LambdaQueryWrapper<AiAgentTodo>().and(w -> {
                    if (includeLegacy) { w.isNull(AiAgentTodo::getApproverIds).or(); }
                    w.apply("JSON_CONTAINS(approver_ids, {0})", user.toString());
                })
                .eq(status != null && !status.isBlank(), AiAgentTodo::getStatus, status)
                .orderByDesc(AiAgentTodo::getId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AiAgentRun handleTodo(Long todoId, boolean approved, String comment) {
        Long actor = approvalUser();
        AiAgentTodo todo = todoMapper.selectById(todoId);
        if (todo == null) {
            throw new BusinessException("待办不存在");
        }
        boolean assigned = todo.getApproverIds() != null;
        if (assigned) {
            // 与分页使用相同的租户和候选人谓词，不信任前端传入的待办 ID。
            if (!todoMapper.exists(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getId, todoId)
                    .apply("JSON_CONTAINS(approver_ids, {0})", actor.toString()))) {
                throw new BusinessException(403, "当前用户不在待办审批人范围内");
            }
        } else if (!hasAuthority(approved ? "ai:agent:approve" : "ai:agent:reject")) {
            throw new BusinessException(403, "缺少待办办理权限");
        }
        if (!AiAgentTodo.STATUS_PENDING.equals(todo.getStatus())) {
            throw new BusinessException("待办已处理");
        }
        AiAgentRun run = runMapper.selectById(todo.getRunId());
        if (run == null || !AiAgentRun.STATUS_WAITING_APPROVAL.equals(run.getStatus())) {
            throw new BusinessException("关联运行不在待确认状态");
        }

        todo.setStatus(approved ? AiAgentTodo.STATUS_APPROVED : AiAgentTodo.STATUS_REJECTED);
        todo.setHandlerId(SecurityHelper.getCurrentUserId());
        todo.setHandlerName(SecurityHelper.getCurrentUsername());
        todo.setHandleComment(comment);
        todo.setHandleTime(LocalDateTime.now());
        // 条件更新抢占：仅当仍处 PENDING 才写入处理结论（并发双审批只有一个成功，
        // 输家 0 行命中——避免双双恢复图执行造成双倍 LLM/工具调用）
        int claimed = todoMapper.update(null, new LambdaUpdateWrapper<AiAgentTodo>()
                .eq(AiAgentTodo::getId, todo.getId())
                .eq(AiAgentTodo::getStatus, AiAgentTodo.STATUS_PENDING)
                .set(AiAgentTodo::getStatus, todo.getStatus())
                .set(AiAgentTodo::getHandlerId, todo.getHandlerId())
                .set(AiAgentTodo::getHandlerName, todo.getHandlerName())
                .set(AiAgentTodo::getHandleComment, todo.getHandleComment())
                .set(AiAgentTodo::getHandleTime, todo.getHandleTime()));
        if (claimed == 0) {
            throw new BusinessException("待办已被处理");
        }

        if (assigned) {
            commands.decide(run, actor, approved);
            return run;
        }
        int resumed = runMapper.update(null, new LambdaUpdateWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, run.getId())
                .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_WAITING_APPROVAL)
                .set(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING)
                .set(AiAgentRun::getEndTime, null)
                .set(AiAgentRun::getErrorMsg, null));
        if (resumed == 0) {
            throw new BusinessException("关联运行不在待确认状态");
        }
        run.setStatus(AiAgentRun.STATUS_RUNNING);
        run.setEndTime(null);
        run.setErrorMsg(null);
        // 三项写入同一事务，掉电或线程池饱和时由持久化队列继续投递。
        approvals.enqueue(run, todoId, approved);
        return run;
    }
}
