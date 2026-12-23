package com.forge.modules.workflow.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.workflow.service.WfFormReviewService;
import com.forge.modules.workflow.service.WfFormReviewService.Check;
import com.forge.modules.workflow.service.WfFormReviewService.Review;
import com.forge.modules.workflow.service.WfFormReviewService.Selection;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 处理任务抽屉中的只读审核。复用查看与办理权限，材料授权在服务层按任务逐次验证。 */
@Tag(name = "表单智能审核")
@RestController
@RequestMapping("/workflow/task/{taskId}/form-review")
@RequiredArgsConstructor
public class WfFormReviewController {
    private static final String REVIEW = "hasAuthority('workflow:task:query') and "
            + "hasAuthority('workflow:instance:query') and hasAuthority('workflow:task:complete')";
    private final WfFormReviewService service;
    private final BusinessAiEntryPolicy businessAi;

    /** 读取可核对的字段和本地检查结果，不产生模型调用。 */
    @GetMapping
    @Operation(summary = "检查本人待办申请材料")
    @PreAuthorize(REVIEW)
    public Result<Review> inspect(@PathVariable long taskId) {
        businessAi.requireEnabled();
        return Result.success(service.inspect(taskId));
    }

    /** 显式按勾选范围分析，避免在操作日志中复制材料或意见。 */
    @PostMapping("/analyze")
    @Operation(summary = "分析选定的申请字段")
    @PreAuthorize(REVIEW)
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:form-review:analyze", count = 6)
    public Result<Review> analyze(@PathVariable long taskId, @Valid @RequestBody Selection request) {
        businessAi.requireEnabled();
        return Result.success(service.analyze(taskId, request));
    }

    /** 仅验证采用条件，不更改审批状态。 */
    @PostMapping("/check")
    @Operation(summary = "复核审核材料与本人待办归属")
    @PreAuthorize(REVIEW)
    public Result<Boolean> check(@PathVariable long taskId, @Valid @RequestBody Check request) {
        businessAi.requireEnabled();
        service.check(taskId, request.version());
        return Result.success(true);
    }
}
