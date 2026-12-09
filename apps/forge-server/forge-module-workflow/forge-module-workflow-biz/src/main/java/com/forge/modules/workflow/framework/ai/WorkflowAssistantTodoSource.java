package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.api.agent.AssistantTodoSource;
import com.forge.modules.workflow.dto.task.TaskQueryRequest;
import com.forge.modules.workflow.dto.task.TaskResponse;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.task.WfTaskQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;

/** 在助手内复用流程「我的待办」的权限与本人归属过滤。 */
@Component
@RequiredArgsConstructor
class WorkflowAssistantTodoSource implements AssistantTodoSource {

    private final WfTaskQueryService queries;

    @Override
    public String sourceName() {
        return "流程待办";
    }

    @Override
    public boolean allowed() {
        return WorkflowPermissionSupport.hasAuthority("workflow:task:list");
    }

    @Override
    public TodoPage pending(int limit) {
        var request = new TaskQueryRequest();
        request.setPageSize(limit);
        var page = queries.getTodoTasks(request);
        return new TodoPage(page.getTotal(), page.getRecords().stream().map(this::summary).toList());
    }

    /** 仅投影任务摘要，不传递流程变量、业务单据内容或办理人员。 */
    private TodoItem summary(TaskResponse task) {
        String title = task.getInstanceTitle() == null || task.getInstanceTitle().isBlank()
                ? task.getProcessDefinitionName() : task.getInstanceTitle();
        var createdAt = task.getCreateTime() == null ? null
                : LocalDateTime.ofInstant(task.getCreateTime().toInstant(), ZoneId.systemDefault());
        return new TodoItem(title, task.getName(), createdAt);
    }
}
