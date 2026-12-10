package com.forge.modules.contract.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.contract.dto.ContractReviewDtos.Report;
import com.forge.modules.contract.dto.ContractReviewDtos.ReportView;
import com.forge.modules.contract.framework.ai.ContractReviewTaskDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 合同详情发起评审及定位本人报告的业务入口，任务列表和重试沿用 AI 接口。 */
@Tag(name = "合同评审")
@RestController
@RequestMapping("/contract/contract/{contractId}/review-tasks")
@PreAuthorize("hasAuthority('contract:contract:list') and hasAuthority('contract:contract:review')")
@RequiredArgsConstructor
public class ContractReviewController {
    private final ContractReviewTaskDefinition review;
    private final AgentTaskRuntime tasks;

    /** 手动提交指定合同的已保存草稿，返回通用任务进度。 */
    @Operation(summary = "发起合同评审")
    @PostMapping
    @RateLimiter(keyType = RateLimiter.KeyType.USER, time = 60, count = 10)
    @OperationLog(title = "合同评审", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<AgentTaskRuntime.View> submit(@PathVariable Long contractId) {
        return Result.success(tasks.submit(review, review.prepare(contractId)));
    }

    /** 只读取发起人的评审报告，可定位时一并返回本版纯文本正文，禁止缓存。 */
    @Operation(summary = "查看本人合同评审报告")
    @GetMapping("/{taskId}/report")
    public ResponseEntity<Result<ReportView>> report(@PathVariable Long contractId, @PathVariable Long taskId) {
        var result = (Report) tasks.result(taskId, ContractReviewTaskDefinition.CODE);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(review.locate(contractId, result)));
    }
}
