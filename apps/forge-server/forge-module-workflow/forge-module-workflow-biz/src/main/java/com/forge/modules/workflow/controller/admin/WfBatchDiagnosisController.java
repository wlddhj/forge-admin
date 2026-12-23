package com.forge.modules.workflow.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.workflow.framework.ai.WorkflowBatchDiagnosisTask;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.DigestUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 工作流只负责提交本租户的批量诊断。列表、结果和重试均由 AI 底座提供。 */
@Tag(name = "流程批量诊断")
@RestController
@RequestMapping("/workflow/instance/diagnosis")
@RequiredArgsConstructor
public class WfBatchDiagnosisController {
    private final WorkflowBatchDiagnosisTask definition;
    private final AgentTaskRuntime tasks;
    private final BusinessAiEntryPolicy businessAi;

    /** 一次最多选十个实例 ID，后台只执行现有的只读诊断。 */
    public record Request(@NotNull @Size(min = 1, max = WorkflowBatchDiagnosisTask.MAX_INSTANCES)
                          List<@NotNull @Positive Long> instanceIds) {}

    /** 校验每个实例后提交后台任务，当前用户同时只运行一份批量诊断。 */
    @Operation(summary = "提交流程实例批量诊断")
    @PostMapping("/batch")
    @PreAuthorize("hasAuthority('workflow:instance:query') and hasAuthority('workflow:callback:query')")
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:instance:diagnosis:batch", count = 3)
    @OperationLog(title = "流程实例批量诊断", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<AgentTaskRuntime.View> submit(@Valid @RequestBody Request request) {
        businessAi.requireEnabled();
        var input = definition.prepare(request.instanceIds());
        var selectedIds = definition.submissionIdentity(input);
        var subject = DigestUtils.md5DigestAsHex(String.join(",", selectedIds).getBytes(StandardCharsets.UTF_8));
        var submission = new AgentTaskRuntime.Submission<>(WorkflowBatchDiagnosisTask.SCOPE, subject,
                "流程批量诊断（" + input.targets().size() + " 个实例）", input.targets().size(), input);
        return Result.success(tasks.submit(definition, submission));
    }
}
