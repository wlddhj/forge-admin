package com.forge.modules.contract.service;

import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.contract.dto.TemplateDtos.AiDraftTaskResponse;
import com.forge.modules.contract.dto.TemplateDtos.DraftPreview;
import com.forge.modules.contract.framework.ai.ContractDraftTaskDefinition;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Brief;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** 合同起草的提交及旧接口兼容层。任务状态和执行全部委托 AI 底座。 */
@Service
@RequiredArgsConstructor
public class ContractDraftTaskService {
    private final AgentTaskRuntime tasks;
    private final ContractDraftTaskDefinition definition;

    /** 在合同入口校验模板或分类后冻结需求，并将任务提交给 AI 底座。 */
    public AiDraftTaskResponse submit(Brief brief, int chapterCount, Long templateId) {
        var input = new ContractDraftTaskDefinition.Input(brief.categoryId(), brief.categoryName(), brief.requirements(),
                brief.templateName(), chapterCount);
        var request = new AgentTaskRuntime.Submission<>(ContractDraftTaskDefinition.scope(templateId),
                Long.toString(brief.categoryId()), templateId == null ? brief.categoryName() : brief.templateName(), chapterCount, input);
        return response(tasks.submit(definition, request));
    }

    /** 为存量客户端保留原合同任务列表的字段。新客户端使用共用任务列表。 */
    public List<AiDraftTaskResponse> list(Long templateId, Long categoryId) {
        var subject = categoryId == null ? null : categoryId.toString();
        return tasks.list(definition.code(), ContractDraftTaskDefinition.scope(templateId), subject).stream()
                .map(ContractDraftTaskService::response).toList();
    }

    /** 存量重试路径兼容原模板范围，实际重试由共用接口同一实现处理。 */
    public AiDraftTaskResponse retry(Long taskId, Long templateId) {
        return response(tasks.retry(taskId, definition.code(), ContractDraftTaskDefinition.scope(templateId)));
    }

    /** 存量预览路径只能读取调用者自己的合同草稿，模板仍由用户手动保存。 */
    public DraftPreview preview(Long taskId) {
        return definition.resultType().cast(tasks.result(taskId, definition.code()));
    }

    private static AiDraftTaskResponse response(AgentTaskRuntime.View task) {
        return new AiDraftTaskResponse(task.id(), ContractDraftTaskDefinition.templateId(task.scope()), Long.valueOf(task.subject()),
                task.title(), task.status(), task.completed(), task.total(), task.message(), task.runId(), task.createTime());
    }
}
