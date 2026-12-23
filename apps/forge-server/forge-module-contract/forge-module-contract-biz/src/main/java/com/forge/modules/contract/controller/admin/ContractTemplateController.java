package com.forge.modules.contract.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.contract.dto.TemplateDtos;
import com.forge.modules.contract.framework.ai.ContractLongDraftService;
import com.forge.modules.contract.framework.ai.ContractReferenceClauses;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.service.ContractDraftTaskService;
import com.forge.modules.contract.service.ContractTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 合同模板管理
 *
 * @author forge-admin
 */
@Tag(name = "合同模板管理")
@RestController
@RequestMapping("/contract/template")
@RequiredArgsConstructor
public class ContractTemplateController {

    private final ContractTemplateService templateService;
    private final ContractTemplateDraftAgent draftAgent;
    private final AgentRuntime agentRuntime;
    private final ContractLongDraftService longDraftService;
    private final ContractDraftTaskService draftTasks;
    private final ContractReferenceClauses clauseSearch;
    private final BusinessAiEntryPolicy businessAi;

    @Operation(summary = "分页查询模板")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('contract:template:list')")
    public Result<PageResult<TemplateDtos.TemplateResponse>> list(
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) Integer status) {
        Page<TemplateDtos.TemplateResponse> page =
                templateService.pageTemplates(pageNum, pageSize, name, categoryId, status);
        return Result.success(PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()));
    }

    @Operation(summary = "启用中的模板下拉（合同新建用）")
    @GetMapping("/list-enabled")
    @PreAuthorize("hasAuthority('contract:contract:create')")
    public Result<?> listEnabled() {
        return Result.success(templateService.listEnabled());
    }

    @Operation(summary = "新建模板")
    @PostMapping
    @PreAuthorize("hasAuthority('contract:template:create')")
    @OperationLog(title = "合同模板管理", businessType = OperationLog.BusinessType.INSERT)
    public Result<Long> create(@Valid @RequestBody TemplateDtos.CreateRequest request) {
        return Result.success(templateService.createTemplate(request));
    }

    /** 为当前用户授权的分类生成编辑器预览。返回运行状态，模板内容由用户另行保存。 */
    @Operation(summary = "生成合同模板初稿预览")
    @PostMapping("/draft-preview")
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    public Result<TemplateDtos.AiDraftResponse> draftPreview(@Valid @RequestBody TemplateDtos.AiDraftRequest request) {
        businessAi.requireEnabled();
        return generateDraft(newDraftBrief(request.categoryId(), request.requirements()));
    }

    /** 按当前租户内的模板和分类生成正文预览，模板和版本由用户在编辑器另行保存。 */
    @Operation(summary = "为现有合同模板起草正文预览")
    @PostMapping("/{id}/draft-preview")
    @PreAuthorize("hasAuthority('contract:template:version')")
    public Result<TemplateDtos.AiDraftResponse> editorDraftPreview(@PathVariable Long id,
            @Valid @RequestBody TemplateDtos.AiEditorDraftRequest request) {
        businessAi.requireEnabled();
        return generateDraft(editorDraftBrief(id, request.requirements()));
    }

    /** 在启用的叶子分类下分章生成新模板。SSE 仅回传进度和完整预览，由用户另行保存。 */
    @Operation(summary = "分章生成合同模板初稿")
    @PostMapping(value = "/long-draft/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    public ResponseEntity<SseEmitter> longDraftPreview(@Valid @RequestBody TemplateDtos.AiLongDraftRequest request) {
        businessAi.requireEnabled();
        return streamDraft(newDraftBrief(request.categoryId(), request.requirements()), request.chapterCount());
    }

    /** 为当前租户的现有模板分章生成正文，完整预览应用后仍使用原有版本保存接口。 */
    @Operation(summary = "为现有合同模板分章起草正文")
    @PostMapping(value = "/{id}/long-draft/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('contract:template:version')")
    public ResponseEntity<SseEmitter> editorLongDraftPreview(@PathVariable Long id,
            @Valid @RequestBody TemplateDtos.AiEditorLongDraftRequest request) {
        businessAi.requireEnabled();
        return streamDraft(editorDraftBrief(id, request.requirements()), request.chapterCount());
    }

    /** 提交起草新模板的后台任务，任务与当前 HTTP 请求独立。 */
    @Operation(summary = "提交新模板分章起草任务")
    @PostMapping("/long-draft/tasks")
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板分章起草", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<TemplateDtos.AiDraftTaskResponse> submitLongDraft(@Valid @RequestBody TemplateDtos.AiLongDraftRequest request) {
        businessAi.requireEnabled();
        return Result.success(draftTasks.submit(newDraftBrief(request.categoryId(), request.requirements()), request.chapterCount(), null));
    }

    /** 提交现有模板的后台任务，生成完成后由用户在该模板编辑器保存版本。 */
    @Operation(summary = "提交现有模板分章起草任务")
    @PostMapping("/{id}/long-draft/tasks")
    @PreAuthorize("hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板分章起草", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<TemplateDtos.AiDraftTaskResponse> submitEditorLongDraft(@PathVariable Long id,
            @Valid @RequestBody TemplateDtos.AiEditorLongDraftRequest request) {
        businessAi.requireEnabled();
        return Result.success(draftTasks.submit(editorDraftBrief(id, request.requirements()), request.chapterCount(), id));
    }

    /** 查看本人起草新模板的任务，可按分类筛选。 */
    @Operation(summary = "查询新模板分章起草任务")
    @GetMapping("/long-draft/tasks")
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    public Result<List<TemplateDtos.AiDraftTaskResponse>> listLongDraftTasks(@RequestParam(required = false) Long categoryId) {
        return Result.success(draftTasks.list(null, categoryId));
    }

    /** 查看本人在指定现有模板上的起草进度和结果状态。 */
    @Operation(summary = "查询现有模板分章起草任务")
    @GetMapping("/{id}/long-draft/tasks")
    @PreAuthorize("hasAuthority('contract:template:version')")
    public Result<List<TemplateDtos.AiDraftTaskResponse>> listEditorLongDraftTasks(@PathVariable Long id) {
        return Result.success(draftTasks.list(id, null));
    }

    /** 将本人的新模板起草任务重新排队，从上次保存的进度继续。 */
    @Operation(summary = "重试新模板分章起草任务")
    @PostMapping("/long-draft/tasks/{taskId}/retry")
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    @OperationLog(title = "重试合同模板分章起草", businessType = OperationLog.BusinessType.UPDATE,
            isSaveResponseData = false)
    public Result<TemplateDtos.AiDraftTaskResponse> retryLongDraftTask(@PathVariable Long taskId) {
        businessAi.requireEnabled();
        return Result.success(draftTasks.retry(taskId, null));
    }

    /** 将本人在指定模板上的起草任务重新排队，保留已完成章节。 */
    @Operation(summary = "重试现有模板分章起草任务")
    @PostMapping("/{id}/long-draft/tasks/{taskId}/retry")
    @PreAuthorize("hasAuthority('contract:template:version')")
    @OperationLog(title = "重试合同模板分章起草", businessType = OperationLog.BusinessType.UPDATE,
            isSaveResponseData = false)
    public Result<TemplateDtos.AiDraftTaskResponse> retryEditorLongDraftTask(@PathVariable Long id, @PathVariable Long taskId) {
        businessAi.requireEnabled();
        return Result.success(draftTasks.retry(taskId, id));
    }

    /** 获取本人已完成任务的可编辑预览，读取预览不产生模板或版本。 */
    @Operation(summary = "预览已完成的合同起草任务")
    @GetMapping("/long-draft/tasks/{taskId}/preview")
    @PreAuthorize("hasAuthority('contract:template:version')")
    public ResponseEntity<Result<TemplateDtos.DraftPreview>> previewLongDraftTask(@PathVariable Long taskId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(draftTasks.preview(taskId)));
    }

    private ContractTemplateDraftAgent.Brief newDraftBrief(Long categoryId, String requirements) {
        return new ContractTemplateDraftAgent.Brief(categoryId, templateService.getDraftCategoryName(categoryId), requirements, null);
    }

    private ContractTemplateDraftAgent.Brief editorDraftBrief(Long id, String requirements) {
        var template = templateService.getTemplate(id);
        // 已绑定的分类仍可用于起草已有模板，例如分类停用后维护存量模板版本。
        if (template.getCategoryName() == null) {
            throw new BusinessException(404, "合同分类不存在");
        }
        return new ContractTemplateDraftAgent.Brief(template.getCategoryId(), template.getCategoryName(), requirements, template.getName());
    }

    /** 分类由调用方按入口解析，预览调用独立于模板写入事务。 */
    private Result<TemplateDtos.AiDraftResponse> generateDraft(ContractTemplateDraftAgent.Brief brief) {
        var outcome = agentRuntime.runOn(draftAgent, Long.toString(brief.categoryId()), () -> withReferences(brief));
        var preview = outcome.value() == null ? null : outcome.value().toPreview();
        return Result.success(new TemplateDtos.AiDraftResponse(outcome.runId(), outcome.status().name(), preview));
    }

    /** 关闭代理缓冲，确保目录和章节进度逐帧送达。 */
    private ResponseEntity<SseEmitter> streamDraft(ContractTemplateDraftAgent.Brief brief, int chapterCount) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
                .body(longDraftService.stream(withReferences(brief), chapterCount));
    }

    /** SSE 切换执行线程前，使用当前请求的业务权限读取参考条款。 */
    private ContractTemplateDraftAgent.Brief withReferences(ContractTemplateDraftAgent.Brief brief) {
        return brief.withReferences(clauseSearch.load(brief.categoryId(), brief.requirements()));
    }

    /** 用户在编辑器确认后创建草稿和首版，返回草稿模板 ID。 */
    @Operation(summary = "保存合同模板草稿及首版")
    @PostMapping("/with-version")
    @PreAuthorize("hasAuthority('contract:template:create') and hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板草稿", businessType = OperationLog.BusinessType.INSERT)
    public Result<Long> createWithVersion(@Valid @RequestBody TemplateDtos.CreateWithVersionRequest request) {
        return Result.success(templateService.createTemplateWithVersion(request));
    }

    @Operation(summary = "修改模板基础信息")
    @PutMapping
    @PreAuthorize("hasAuthority('contract:template:update')")
    @OperationLog(title = "合同模板管理", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> update(@Valid @RequestBody TemplateDtos.UpdateRequest request) {
        templateService.updateTemplate(request);
        return Result.success();
    }

    @Operation(summary = "仅更新纸张配置（编辑器内调整纸张/方向）")
    @PutMapping("/paper")
    @PreAuthorize("hasAuthority('contract:template:update')")
    @OperationLog(title = "合同模板管理", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> updatePaper(@Valid @RequestBody TemplateDtos.PaperUpdateRequest request) {
        templateService.updatePaper(request);
        return Result.success();
    }

    @Operation(summary = "启用/停用模板")
    @PutMapping("/status")
    @PreAuthorize("hasAuthority('contract:template:status')")
    @OperationLog(title = "合同模板管理", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> changeStatus(@Valid @RequestBody TemplateDtos.StatusRequest request) {
        templateService.changeStatus(request.getId(), request.getStatus());
        return Result.success();
    }

    @Operation(summary = "模板详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('contract:template:list')")
    public Result<TemplateDtos.TemplateResponse> getInfo(@PathVariable Long id) {
        return Result.success(templateService.getTemplate(id));
    }

    @Operation(summary = "分页查询版本历史")
    @GetMapping("/{id}/versions")
    @PreAuthorize("hasAuthority('contract:template:version')")
    public Result<PageResult<TemplateDtos.VersionResponse>> versions(
            @PathVariable Long id,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize) {
        Page<TemplateDtos.VersionResponse> page = templateService.pageVersions(id, pageNum, pageSize);
        return Result.success(PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()));
    }

    @Operation(summary = "版本详情（含内容与字段定义）")
    @GetMapping("/version/{versionId}")
    @PreAuthorize("hasAuthority('contract:template:version')")
    public Result<TemplateDtos.VersionResponse> getVersion(@PathVariable Long versionId) {
        return Result.success(templateService.getVersion(versionId));
    }

    @Operation(summary = "保存新版本（编辑器保存）")
    @PostMapping("/{id}/version")
    @PreAuthorize("hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板版本", businessType = OperationLog.BusinessType.INSERT)
    public Result<Long> saveVersion(@PathVariable Long id,
                                    @Valid @RequestBody TemplateDtos.VersionSaveRequest request) {
        request.setTemplateId(id);
        return Result.success(templateService.saveVersion(request));
    }

    @Operation(summary = "修正版本字段定义（被合同引用的版本禁改）")
    @PutMapping("/version/{versionId}/field-defs")
    @PreAuthorize("hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板版本", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> updateFieldDefs(@PathVariable Long versionId,
                                        @Valid @RequestBody TemplateDtos.FieldDefsUpdateRequest request) {
        request.setVersionId(versionId);
        templateService.updateFieldDefs(request);
        return Result.success();
    }

    @Operation(summary = "回滚：历史版本设为当前")
    @PutMapping("/version/{versionId}/set-current")
    @PreAuthorize("hasAuthority('contract:template:version')")
    @OperationLog(title = "合同模板版本", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Void> setCurrentVersion(@PathVariable Long versionId) {
        templateService.setCurrentVersion(versionId);
        return Result.success();
    }

    @Operation(summary = "删除模板（有合同引用禁删）")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('contract:template:delete')")
    @OperationLog(title = "合同模板管理", businessType = OperationLog.BusinessType.DELETE)
    public Result<Void> remove(@PathVariable Long id) {
        templateService.deleteTemplate(id);
        return Result.success();
    }
}
