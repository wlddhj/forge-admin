package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.AgentTaskFailure;
import com.forge.modules.contract.dto.TemplateDtos.DraftPreview;
import com.forge.modules.contract.framework.ai.ContractDraftTaskDefinition.Input;
import com.forge.modules.contract.framework.ai.ContractLongDraftService.Checkpoint;
import com.forge.modules.contract.service.ContractTemplateService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;

/** 合同任务只定义起草输入、章节检查点、权限和编辑器所需的结果。 */
@Component
@RequiredArgsConstructor
public class ContractDraftTaskDefinition implements AgentTaskDefinition<Input, Checkpoint, DraftPreview> {
    public static final String CODE = "contract-template-long-draft";
    private static final String NEW_SCOPE = "new";
    private static final String TEMPLATE_PREFIX = "template:";

    private final ContractLongDraftService longDraft;
    private final ContractTemplateService templates;

    /** 持久化起草需求和当时的模板上下文。字段同时由旧任务迁移脚本生成。 */
    public record Input(Long categoryId, String categoryName, String requirements, String templateName, int chapterCount) {}

    @Override public boolean businessEntry() { return true; }
    @Override public String code() { return CODE; }
    @Override public Class<Input> inputType() { return Input.class; }
    @Override public Class<Checkpoint> checkpointType() { return Checkpoint.class; }
    @Override public Class<DraftPreview> resultType() { return DraftPreview.class; }

    @Override
    public Set<String> permissions(String scope) {
        if (NEW_SCOPE.equals(scope)) return Set.of("contract:template:create", "contract:template:version");
        if (!scope.matches("template:[1-9][0-9]{0,18}")) throw new BusinessException(404, "合同起草范围不存在");
        // 过滤超过长整型范围的历史编号，避免批量授权时影响其他记录。
        try {
            templateId(scope);
        } catch (NumberFormatException malformed) {
            throw new BusinessException(404, "合同起草范围不存在");
        }
        return Set.of("contract:template:version");
    }

    @Override
    public void authorize(String scope) {
        Long id = templateId(scope);
        if (id != null) templates.getTemplate(id);
    }

    /** 新建范围只依赖创建与版本权限，编辑已有模板还须复核模板是否可见。 */
    @Override
    public Set<String> visibleScopes(Set<String> scopes) {
        var visible = new java.util.HashSet<String>();
        if (scopes.contains(NEW_SCOPE)) visible.add(NEW_SCOPE);
        var ids = scopes.stream().filter(s -> !NEW_SCOPE.equals(s)).map(ContractDraftTaskDefinition::templateId).toList();
        templates.visibleTemplateIds(ids).forEach(id -> visible.add(scope(id)));
        return visible;
    }

    @Override
    public String activeGroup(String scope, String subject) {
        return NEW_SCOPE.equals(scope) ? subject : "template";
    }

    @Override
    public DraftPreview execute(Input input, Context<Checkpoint> context) {
        var brief = new ContractTemplateDraftAgent.Brief(input.categoryId(), input.categoryName(), input.requirements(), input.templateName());
        templates.getDraftCategoryName(input.categoryId());
        var saved = context.checkpoint();
        if (context.completed() != (saved == null ? 0 : saved.chapters().size())) {
            throw new IllegalStateException("合同起草检查点与记录进度不匹配");
        }
        try {
            return longDraft.generate(brief, input.chapterCount(), saved, progress -> {
                // 合并只使用已落库的章节，即使中断也可以安全重新合并。
                if (!"MERGE".equals(progress.stage())) context.progress(progress.message());
            }, updated -> context.save(updated.chapters().size(), updated));
        } catch (ContractLongDraftService.IncompleteDraft failed) {
            throw new AgentTaskFailure(failed.getMessage(), failed.runId());
        }
    }

    /** 空模板 ID 对应模板管理列表中的新模板任务。 */
    public static String scope(Long templateId) {
        return templateId == null ? NEW_SCOPE : TEMPLATE_PREFIX + templateId;
    }

    /** 将任务范围还原成兼容的模板 ID。 */
    public static Long templateId(String scope) {
        return NEW_SCOPE.equals(scope) ? null : Long.valueOf(scope.substring(TEMPLATE_PREFIX.length()));
    }
}
