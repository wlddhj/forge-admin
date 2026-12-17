package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.experience.ExperienceService;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Adopt;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Reject;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Statistics;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 个人验收与租户审阅分权。操作日志不复制候选内容或请求体。 */
@Validated
@Tag(name = "经验复用")
@RestController
@RequestMapping("/ai/experience")
@RequiredArgsConstructor
public class AiExperienceController {
    private static final String SUBMIT = "hasAuthority('ai:experience:submit') and hasAuthority('ai:agent:query')";
    private static final String REVIEW = "hasAuthority('ai:experience:review') and hasAuthority('ai:tenant-skill:query')";
    private final ExperienceService service;

    /** 预览本人成功对话的脱敏方法，已提交时返回该运行唯一的候选。 */
    @Operation(summary = "预览运行经验")
    @GetMapping("/run/{runId}")
    @PreAuthorize(SUBMIT)
    public Result<Entry> preview(@PathVariable @Positive long runId) {
        return Result.success(service.preview(runId));
    }

    /** 确认已验收原结果并分享所预览的方法，不发布技能。 */
    @Operation(summary = "提交运行经验")
    @PostMapping("/run/{runId}")
    @PreAuthorize(SUBMIT)
    @OperationLog(title = "提交运行经验", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Entry> submit(@PathVariable @Positive long runId, @Valid @RequestBody Submit input) {
        return Result.success(service.submit(runId, input));
    }

    /** 仅本人可撤回当前租户内的待审候选。 */
    @Operation(summary = "撤回经验候选")
    @PostMapping("/{id}/withdraw")
    @PreAuthorize(SUBMIT)
    @OperationLog(title = "撤回经验候选", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> withdraw(@PathVariable @Positive long id) {
        service.withdraw(id);
        return Result.success();
    }

    /** 返回当前租户各状态的候选数和当前用户可审阅数，不接收租户或用户参数。 */
    @Operation(summary = "统计租户经验候选")
    @GetMapping("/statistics")
    @PreAuthorize(REVIEW)
    public Result<Statistics> statistics() {
        return Result.success(service.statistics());
    }

    /** 在当前租户内按状态分页，未指定状态时返回全部。 */
    @Operation(summary = "查看租户经验候选")
    @GetMapping("/list")
    @PreAuthorize(REVIEW)
    public Result<PageResult<Entry>> page(
            @RequestParam(required = false) @Pattern(regexp = "PENDING|ADOPTED|REJECTED|WITHDRAWN") String state,
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(service.page(state, pageNum, pageSize));
    }

    /** 驳回指定内容并记录受控原因，提交人不可自审。 */
    @Operation(summary = "驳回经验候选")
    @PostMapping("/{id}/reject")
    @PreAuthorize(REVIEW)
    @OperationLog(title = "驳回经验候选", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> reject(@PathVariable @Positive long id, @Valid @RequestBody Reject input) {
        service.reject(id, input);
        return Result.success();
    }

    /** 采纳另需私有技能编辑权，返回新工作稿编号。 */
    @Operation(summary = "采纳为租户技能草稿")
    @PostMapping("/{id}/adopt")
    @PreAuthorize(REVIEW + " and hasAuthority('ai:tenant-skill:edit')")
    @OperationLog(title = "采纳经验为技能草稿", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> adopt(@PathVariable @Positive long id, @Valid @RequestBody Adopt input) {
        return Result.success(service.adopt(id, input));
    }
}
