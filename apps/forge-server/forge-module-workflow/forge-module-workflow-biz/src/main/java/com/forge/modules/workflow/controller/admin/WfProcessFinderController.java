package com.forge.modules.workflow.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.RateLimiter;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.workflow.service.WfProcessFinderService;
import com.forge.modules.workflow.service.WfProcessFinderService.Candidate;
import com.forge.modules.workflow.service.WfProcessFinderService.Check;
import com.forge.modules.workflow.service.WfProcessFinderService.Request;
import com.forge.modules.workflow.service.WfProcessFinderService.Results;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 审批流程页的只读查找入口，沿用列表、详情与发起权限。 */
@Tag(name = "自然语言找流程")
@RestController
@RequestMapping("/workflow/process-definition/finder")
@RequiredArgsConstructor
public class WfProcessFinderController {
    private static final String START = "hasAuthority('workflow:process:list') and "
            + "hasAuthority('workflow:process:query') and hasAuthority('workflow:instance:start')";
    private final WfProcessFinderService service;
    private final BusinessAiEntryPolicy businessAi;

    /** 说明只经请求体传递，不进入 URL 或操作日志。 */
    @PostMapping
    @Operation(summary = "查找本人可发起的流程")
    @PreAuthorize(START)
    @RateLimiter(keyType = RateLimiter.KeyType.USER, keyPrefix = "workflow:process:finder", count = 6)
    public Result<Results> find(@Valid @RequestBody Request request) {
        businessAi.requireEnabled();
        return Result.success(service.find(request));
    }

    /** 复核选中的流程或重选列表，不产生模型用量或实例。 */
    @PostMapping("/check")
    @Operation(summary = "复核可发起的流程")
    @PreAuthorize(START)
    public Result<List<Candidate>> check(@Valid @RequestBody Check check) {
        businessAi.requireEnabled();
        return Result.success(service.check(check));
    }
}
