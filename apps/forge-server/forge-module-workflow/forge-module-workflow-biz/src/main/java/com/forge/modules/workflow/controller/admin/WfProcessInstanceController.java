package com.forge.modules.workflow.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.SecurityUtils;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.dto.bizview.WfBizViewResponse;
import com.forge.modules.workflow.dto.comment.ApprovalCommentResponse;
import com.forge.modules.workflow.dto.instance.AiDecisionResponse;
import com.forge.modules.workflow.dto.instance.ApprovalDetailResponse;
import com.forge.modules.workflow.dto.instance.InstanceCopyRequest;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;
import com.forge.modules.workflow.dto.instance.InstanceUrgeRequest;
import com.forge.modules.workflow.dto.instance.ProcessInstanceQueryRequest;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.dto.instance.ProcessStartRequest;
import com.forge.modules.workflow.framework.ai.WorkflowProgressAgent;
import com.forge.modules.workflow.service.WfProcessInstanceCopyService;
import com.forge.modules.workflow.service.WfProcessDiagnosisService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import com.forge.modules.workflow.service.WfTaskService;
import com.forge.modules.workflow.service.bizview.WfBizViewService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 流程实例管理控制器
 *
 * @author forge-admin
 */
@Tag(name = "流程实例管理")
@RestController
@RequestMapping("/workflow/instance")
@RequiredArgsConstructor
public class WfProcessInstanceController {

    private final WfProcessInstanceService wfProcessInstanceService;
    private final WfProcessInstanceCopyService wfProcessInstanceCopyService;
    private final WfTaskService wfTaskService;
    private final WfBizViewService wfBizViewService;
    private final WfProcessDiagnosisService wfProcessDiagnosisService;
    private final WorkflowProgressAgent progressAgent;
    private final ObjectProvider<AgentRuntime> aiRuntime;
    private final BusinessAiEntryPolicy businessAi;

    @Operation(summary = "分页查询流程实例")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('workflow:instance:list')")
    public Result<PageResult<ProcessInstanceResponse>> list(ProcessInstanceQueryRequest request) {
        Page<ProcessInstanceResponse> page = wfProcessInstanceService.pageInstance(request);
        PageResult<ProcessInstanceResponse> result = PageResult.of(
                page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()
        );
        return Result.success(result);
    }

    @Operation(summary = "查询我的流程实例")
    @GetMapping("/my")
    @PreAuthorize("hasAuthority('workflow:instance:list')")
    public Result<PageResult<ProcessInstanceResponse>> myInstances(ProcessInstanceQueryRequest request) {
        Page<ProcessInstanceResponse> page = wfProcessInstanceService.getMyInstances(request);
        PageResult<ProcessInstanceResponse> result = PageResult.of(
                page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()
        );
        return Result.success(result);
    }

    @Operation(summary = "获取流程实例详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<ProcessInstanceResponse> getInfo(@PathVariable String id) {
        return Result.success(wfProcessInstanceService.getInstanceById(id));
    }

    /**
     * 排查当前实例的终态业务回调。响应包含只读证据与可选 AI 建议。
     */
    @Operation(summary = "排查流程实例审批进度及回调异常")
    @PostMapping("/{id}/diagnosis")
    @PreAuthorize("hasAuthority('workflow:instance:query') and hasAuthority('workflow:callback:query')")
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:instance:diagnosis", count = 6)
    public Result<InstanceDiagnosisResponse> diagnose(@PathVariable String id) {
        businessAi.requireEnabled();
        return Result.success(wfProcessDiagnosisService.diagnose(id));
    }

    /** 返回当前租户内实例的只读进度摘要。运行状态和通过验收的摘要由底座封装。 */
    @Operation(summary = "生成流程实例进度摘要")
    @PostMapping("/{id}/progress-summary")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:instance:progress-summary", count = 6)
    public Result<AgentOutcome.View<WorkflowProgressAgent.Summary>> summarizeProgress(@PathVariable String id) {
        businessAi.requireEnabled();
        var runtime = aiRuntime.getIfAvailable();
        if (runtime == null) throw new BusinessException(503, "AI 服务未启用");
        return Result.success(runtime.runOn(progressAgent, id, () -> progressAgent.load(id)).view());
    }

    @Operation(summary = "发起流程")
    @PostMapping("/start")
    @PreAuthorize("hasAuthority('workflow:instance:start')")
    @OperationLog(title = "流程实例管理", businessType = OperationLog.BusinessType.INSERT)
    public Result<Void> startProcess(@Valid @RequestBody ProcessStartRequest request) {
        wfBizViewService.validateExternalBusinessKey(request.getBusinessKey());
        wfProcessInstanceService.startProcess(request);
        return Result.success();
    }

    @Operation(summary = "取消流程实例")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('workflow:instance:cancel')")
    @OperationLog(title = "流程实例管理", businessType = OperationLog.BusinessType.DELETE)
    public Result<Void> cancel(@PathVariable String id) {
        wfProcessInstanceService.cancelProcess(id);
        return Result.success();
    }

    @Operation(summary = "手动抄送流程实例（发起人/管理员）")
    @PostMapping("/{id}/copy")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    @OperationLog(title = "流程实例管理", businessType = OperationLog.BusinessType.INSERT)
    public Result<Void> copyInstance(@PathVariable String id, @Valid @RequestBody InstanceCopyRequest request) {
        wfProcessInstanceCopyService.manualCopy(id, request.getCopyUserIds(), request.getReason());
        return Result.success();
    }

    @Operation(summary = "催办流程实例（发起人/管理员，催全部活动审批任务）")
    @PostMapping("/{id}/urge")
    @PreAuthorize("hasAuthority('workflow:instance:urge')")
    @OperationLog(title = "流程实例管理", businessType = OperationLog.BusinessType.OTHER)
    public Result<Void> urgeInstance(@PathVariable String id, @RequestBody(required = false) InstanceUrgeRequest request) {
        wfTaskService.urgeInstance(id, request == null ? null : request.getComment());
        return Result.success();
    }

    @Operation(summary = "唤醒流程实例（发起人/管理员，恢复已结束实例）")
    @PostMapping("/{id}/resume")
    @PreAuthorize("hasAuthority('workflow:instance:resume')")
    @OperationLog(title = "流程实例管理", businessType = OperationLog.BusinessType.OTHER)
    public Result<Void> resumeInstance(@PathVariable String id) {
        wfProcessInstanceService.resumeInstance(id);
        return Result.success();
    }

    @Operation(summary = "获取流程实例高亮流程图")
    @GetMapping("/{id}/diagram")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public ResponseEntity<byte[]> getDiagram(@PathVariable String id) {
        try (var inputStream = wfProcessInstanceService.getInstanceDiagram(id)) {
            byte[] diagramBytes = inputStream.readAllBytes();
            // FlowLongDiagramGenerator 生成 SVG 格式
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_TYPE, "image/svg+xml")
                    .body(diagramBytes);
        } catch (IOException e) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @Operation(summary = "获取流程实例审批意见")
    @GetMapping("/{id}/comments")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<List<ApprovalCommentResponse>> getComments(@PathVariable String id) {
        return Result.success(wfProcessInstanceService.getApprovalComments(id));
    }

    @Operation(summary = "获取流程实例变量")
    @GetMapping("/{id}/variables")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<Map<String, Object>> getVariables(@PathVariable String id) {
        return Result.success(wfProcessInstanceService.getProcessVariables(id));
    }

    @Operation(summary = "获取审批详情（时间线）")
    @GetMapping("/{id}/approval-detail")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<ApprovalDetailResponse> getApprovalDetail(@PathVariable String id) {
        return Result.success(wfProcessInstanceService.getApprovalDetail(id));
    }

    @Operation(summary = "获取实例 AI 决策记录（分支路由 + 审批决策）")
    @GetMapping("/{id}/ai-decisions")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<AiDecisionResponse> getAiDecisions(@PathVariable String id) {
        return Result.success(wfProcessInstanceService.getAiDecisions(id));
    }

    @Operation(summary = "根据业务Key查询流程实例")
    @GetMapping("/by-business-key")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<List<ProcessInstanceResponse>> getByBusinessKey(@RequestParam String businessKey) {
        return Result.success(wfProcessInstanceService.getInstancesByBusinessKey(businessKey));
    }

    @Operation(summary = "根据流程定义和业务Key精确查询流程实例")
    @GetMapping("/by-business-key/{processDefinitionId}/{businessKey}")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<ProcessInstanceResponse> getByProcessAndBusinessKey(
            @PathVariable String processDefinitionId,
            @PathVariable String businessKey) {
        return Result.success(wfProcessInstanceService.getInstanceByBusinessKey(processDefinitionId, businessKey));
    }

    /** 查询流程实例绑定的业务单据视图，需要实例查询权限。 */
    @Operation(summary = "获取业务单据视图（formType=20 业务表单）")
    @GetMapping("/{id}/biz-view")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<WfBizViewResponse> getBizView(@PathVariable String id) {
        return Result.success(wfBizViewService.getBizView(id, SecurityUtils.getCurrentUserId()));
    }

    /** 读取流程实例绑定的单据预览，需要实例查询权限。 */
    @Operation(summary = "获取业务单据预览（如合同 PDF）")
    @GetMapping("/{id}/biz-preview")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public ResponseEntity<byte[]> getBizPreview(@PathVariable String id) {
        WfBizViewService.BizPreviewPayload payload = wfBizViewService.getBizPreview(id, SecurityUtils.getCurrentUserId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, payload.contentType())
                .body(payload.content());
    }

    /** 下载单据范围内的附件，需要实例查询权限。 */
    @Operation(summary = "下载业务单据附件（附件须属于该单据）")
    @GetMapping("/{id}/biz-attachment/{attachmentId}")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public ResponseEntity<InputStreamResource> downloadBizAttachment(@PathVariable String id, @PathVariable Long attachmentId) {
        WfBizViewService.AttachmentPayload payload = wfBizViewService.downloadAttachment(
                id, attachmentId, SecurityUtils.getCurrentUserId());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, payload.contentType() == null
                        ? MediaType.APPLICATION_OCTET_STREAM_VALUE : payload.contentType())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(payload.fileName() == null ? "attachment" : payload.fileName(),
                                StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(new InputStreamResource(payload.content()));
    }
}
