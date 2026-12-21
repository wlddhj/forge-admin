package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.response.AgentConversationResponse;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTodo;

import java.util.List;
import java.util.Map;

/**
 * AI Agent 运行/待办服务
 */
public interface AiAgentRunService {

    /**
     * 分页查询运行记录（agentId/status 可选过滤）
     */
    Map<String, Object> pageRuns(Long agentId, String status, String triggerType, Long conversationId, int pageNum, int pageSize);

    /**
     * 当前用户的 Agent 会话列表（按 conversation 分组的运行记录）
     */
    List<AgentConversationResponse> listConversations();

    /**
     * 删除 Agent 会话：逻辑删除关联运行记录并删除会话本体
     */
    void deleteConversation(Long conversationId);

    /** 按运行归属或任务执行授权独立校验，步骤中可能含有工具输入输出。团队视图只使用附带的 teamProgress。 */
    List<AiAgentRunStep> getSteps(Long runId);

    /** 仅限当前租户本人的对话运行。按序号回放展示事件，不恢复执行或查询外部服务。 */
    List<AgentProgressFrame> getChatProgress(Long runId);

    /** 限定当前租户的本人对话，不接受调度授权或管理员代读。其他情况统一返回 404。 */
    AiAgentRun requireOwnedChatRun(Long runId);

    /** 按编号读取获授权的运行详情。定时任务须核验原执行记录，不接受前端声明的权限。 */
    AiAgentRun getRun(Long id);

    /**
     * 按当前租户与候选人查询待办。assignedOnly 为真时只返回业务模块指派的待办。
     */
    default Map<String, Object> pageTodos(String status, int pageNum, int pageSize, boolean assignedOnly) {
        return pageTodos(status, pageNum, pageSize, assignedOnly, null);
    }

    /** 任务中心定位单条待办时，在原有的候选资格和租户条件上追加编号。 */
    Map<String, Object> pageTodos(String status, int pageNum, int pageSize, boolean assignedOnly, Long todoId);

    /** 查询当前用户被明确指派且尚未处理的待办，只返回列表摘要字段。 */
    Page<AiAgentTodo> pageMyPendingTodoSummaries(int limit);

    /** 管理页面兼容入口，按权限同时列出可办理的通用待办。 */
    default Map<String, Object> pageTodos(String status, int pageNum, int pageSize) {
        return pageTodos(status, pageNum, pageSize, false);
    }

    /**
     * 办理待办并返回已提交的运行状态。业务命令通过后由恢复任务执行，驳回则终止。
     */
    AiAgentRun handleTodo(Long todoId, boolean approved, String comment);
}
