package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer.ApprovalCommitted;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.service.AiAgentRunService;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiAgentRunServiceImpl implements AiAgentRunService {

    private final AiAgentRunMapper runMapper;
    private final AiAgentRunStepMapper runStepMapper;
    private final AiAgentTodoMapper todoMapper;
    private final com.forge.modules.ai.mapper.AiAgentTeamMapper teamMapper;
    private final com.forge.modules.ai.service.AiChatService aiChatService;
    private final ApplicationEventPublisher events;

    @Override
    public Map<String, Object> pageRuns(Long agentId, String status, String triggerType, Long conversationId,
                                         int pageNum, int pageSize) {
        LambdaQueryWrapper<AiAgentRun> wrapper = new LambdaQueryWrapper<>();
        // 运行记录含用户 prompt 摘要与工具入出参：非管理员仅可见本人运行
        if (!SecurityHelper.isAdmin()) {
            wrapper.eq(AiAgentRun::getUserId, SecurityHelper.getCurrentUserId());
        }
        wrapper.eq(agentId != null, AiAgentRun::getAgentId, agentId);
        wrapper.eq(status != null && !status.isBlank(), AiAgentRun::getStatus, status);
        wrapper.eq(triggerType != null && !triggerType.isBlank(), AiAgentRun::getTriggerType, triggerType);
        wrapper.eq(conversationId != null, AiAgentRun::getConversationId, conversationId);
        wrapper.orderByDesc(AiAgentRun::getId);
        Page<AiAgentRun> page = runMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        fillTeamNames(page.getRecords());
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
        requireOwnedRun(runId);
        return runStepMapper.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                .eq(AiAgentRunStep::getRunId, runId)
                .orderByAsc(AiAgentRunStep::getId));
    }

    @Override
    public AiAgentRun getRun(Long id) {
        AiAgentRun run = requireOwnedRun(id);
        fillTeamNames(List.of(run));
        return run;
    }

    /**
     * 运行记录归属校验：非管理员仅可查看本人运行；不存在/无权统一按 404 拒绝。
     * （待办审批页 pageTodos 保持管理员语义不变）
     */
    private AiAgentRun requireOwnedRun(Long runId) {
        AiAgentRun run = runMapper.selectById(runId);
        if (run == null
                || !(SecurityHelper.isAdmin()
                        || Objects.equals(run.getUserId(), SecurityHelper.getCurrentUserId()))) {
            throw new BusinessException(404, "运行记录不存在");
        }
        return run;
    }

    @Override
    public Map<String, Object> pageTodos(String status, int pageNum, int pageSize) {
        LambdaQueryWrapper<AiAgentTodo> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(status != null && !status.isBlank(), AiAgentTodo::getStatus, status);
        wrapper.orderByDesc(AiAgentTodo::getId);
        Page<AiAgentTodo> page = todoMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("records", page.getRecords());
        result.put("total", page.getTotal());
        return result;
    }

    @Override
    @Transactional
    public AiAgentRun handleTodo(Long todoId, boolean approved, String comment) {
        AiAgentTodo todo = todoMapper.selectById(todoId);
        if (todo == null) {
            throw new BusinessException("待办不存在");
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
        events.publishEvent(new ApprovalCommitted(run.getId(), run.getUserId(),
                TenantContextHolder.getTenantId(), approved));
        return run;
    }
}
