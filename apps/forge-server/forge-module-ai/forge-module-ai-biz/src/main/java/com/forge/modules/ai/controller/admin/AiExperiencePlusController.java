package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.experience.ContributionService;
import com.forge.modules.ai.agent.experience.ExperienceService;
import com.forge.modules.ai.agent.experience.ExperienceTraceService;
import com.forge.modules.ai.agent.experience.PersonalMethodService;
import com.forge.modules.ai.agent.experience.PlatformExperienceService;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import com.forge.modules.ai.dto.skill.ExperiencePlus.AcceptCopy;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Copy;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Decision;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Merge;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Method;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Sharing;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Trace;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 三个范围的操作独立授权。方法内容、评测和确认载荷不随操作日志保存。 */
@Validated
@Tag(name = "经验复用增强")
@RestController
@RequestMapping("/ai/experience")
@RequiredArgsConstructor
public class AiExperiencePlusController {
    private static final String PERSONAL = "hasAuthority('ai:experience:submit') and hasAuthority('ai:agent:query')";
    private static final String REVIEW = "hasAuthority('ai:experience:review') and hasAuthority('ai:tenant-skill:query')";
    private static final String AUTHORIZE = REVIEW + " and hasAuthority('ai:experience:authorize')";
    private static final String PLATFORM = "hasAuthority('ai:experience:platform') and hasAuthority('ai:skill:query')";
    private final PersonalMethodService methods;
    private final ExperienceService experience;
    private final ContributionService contributions;
    private final ExperienceTraceService traces;
    private final PlatformExperienceService platform;

    /** 根据脱敏摘要辅助提炼。 */
    @Operation(summary = "根据脱敏摘要辅助提炼")
    @PostMapping("/run/{runId}/assist")
    @PreAuthorize(PERSONAL + " and hasAuthority('ai:experience:assist') and hasAuthority('ai:agent:run')")
    @OperationLog(title = "根据脱敏摘要辅助提炼", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Entry> assist(@PathVariable @Positive long runId) {
        return Result.success(methods.assist(runId));
    }

    /** 仅保存为个人方法。 */
    @Operation(summary = "仅保存为个人方法")
    @PostMapping("/run/{runId}/personal")
    @PreAuthorize(PERSONAL)
    @OperationLog(title = "仅保存为个人方法", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Method> save(
            @PathVariable @Positive long runId,
            @Valid @RequestBody Submit input) {
        return Result.success(methods.save(runId, input));
    }

    /** 分页查看个人方法。 */
    @Operation(summary = "分页查看个人方法")
    @GetMapping("/personal")
    @PreAuthorize(PERSONAL)
    public Result<PageResult<Method>> personal(
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(methods.page(pageNum, pageSize));
    }

    /** 选用本人保存的步骤。 */
    @Operation(summary = "选用本人保存的步骤")
    @GetMapping("/personal/{id}")
    @PreAuthorize(PERSONAL)
    public Result<Method> get(@PathVariable @Positive long id) {
        return Result.success(methods.get(id));
    }

    /** 删除个人方法。 */
    @Operation(summary = "删除个人方法")
    @DeleteMapping("/personal/{id}")
    @PreAuthorize(PERSONAL)
    @OperationLog(title = "删除个人方法", businessType = OperationLog.BusinessType.DELETE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> delete(@PathVariable @Positive long id) {
        methods.delete(id);
        return Result.success();
    }

    /** 查询我的分享和贡献进度。 */
    @Operation(summary = "查询我的分享和贡献进度")
    @GetMapping("/mine")
    @PreAuthorize(PERSONAL)
    public Result<PageResult<Sharing>> mine(
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(contributions.mine(pageNum, pageSize));
    }

    /** 查询本人可审阅的相似候选。 */
    @Operation(summary = "查询本人可审阅的相似候选")
    @GetMapping("/{id}/similar")
    @PreAuthorize(REVIEW)
    public Result<List<Entry>> similar(@PathVariable @Positive long id) {
        return Result.success(experience.similar(id));
    }

    /** 合并采纳两份兼容的待审候选。 */
    @Operation(summary = "合并采纳两份兼容的待审候选")
    @PostMapping("/{id}/merge")
    @PreAuthorize(REVIEW + " and hasAuthority('ai:tenant-skill:edit')")
    @OperationLog(title = "合并采纳两份兼容的待审候选", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> merge(
            @PathVariable @Positive long id,
            @Valid @RequestBody Merge input) {
        return Result.success(experience.merge(id, input));
    }

    /** 追溯租户技能版本及效果。 */
    @Operation(summary = "追溯租户技能版本及效果")
    @GetMapping("/{id}/trace")
    @PreAuthorize(REVIEW)
    public Result<Trace> trace(@PathVariable @Positive long id) {
        return Result.success(traces.trace(id));
    }

    /** 本人另行申请向平台贡献。 */
    @Operation(summary = "本人另行申请向平台贡献")
    @PostMapping("/{id}/contribute")
    @PreAuthorize(PERSONAL + " and hasAuthority('ai:experience:contribute')")
    @OperationLog(title = "本人另行申请向平台贡献", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> request(
            @PathVariable @Positive long id,
            @Valid @RequestBody Submit input) {
        return Result.success(contributions.request(id, input));
    }

    /** 授权前撤回本人的贡献。 */
    @Operation(summary = "授权前撤回本人的贡献")
    @PostMapping("/contributions/{id}/withdraw")
    @PreAuthorize(PERSONAL)
    @OperationLog(title = "授权前撤回本人的贡献", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> withdraw(@PathVariable @Positive long id) {
        contributions.withdraw(id);
        return Result.success();
    }

    /** 查看本租户待授权贡献。 */
    @Operation(summary = "查看本租户待授权贡献")
    @GetMapping("/contributions")
    @PreAuthorize(AUTHORIZE)
    public Result<PageResult<Sharing>> queue(
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(contributions.queue(pageNum, pageSize));
    }

    /** 审核本租户的贡献申请。 */
    @Operation(summary = "审核本租户的贡献申请")
    @PostMapping("/contributions/{id}/decide")
    @PreAuthorize(AUTHORIZE)
    @OperationLog(title = "审核本租户的贡献申请", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> decide(
            @PathVariable @Positive long id,
            @Valid @RequestBody Decision input) {
        contributions.decide(id, input);
        return Result.success();
    }

    /** 分页审阅已授权的平台副本。 */
    @Operation(summary = "分页审阅已授权的平台副本")
    @GetMapping("/copies")
    @PreAuthorize(PLATFORM)
    public Result<PageResult<Copy>> copies(
            @RequestParam(required = false) @Pattern(regexp = "PENDING|ADOPTED|REJECTED") String state,
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(platform.page(state, pageNum, pageSize));
    }

    /** 平台副本转为工作稿。 */
    @Operation(summary = "平台副本转为工作稿")
    @PostMapping("/copies/{id}/adopt")
    @PreAuthorize(PLATFORM + " and hasAuthority('ai:skill:edit')")
    @OperationLog(title = "平台副本转为工作稿", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> adopt(
            @PathVariable @Positive long id,
            @Valid @RequestBody AcceptCopy input) {
        return Result.success(platform.adopt(id, input));
    }

    /** 驳回平台副本。 */
    @Operation(summary = "驳回平台副本")
    @PostMapping("/copies/{id}/reject")
    @PreAuthorize(PLATFORM)
    @OperationLog(title = "驳回平台副本", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> reject(
            @PathVariable @Positive long id,
            @Valid @RequestBody Submit input) {
        platform.reject(id, input.fingerprint());
        return Result.success();
    }

    /** 追溯平台副本的发布版本。 */
    @Operation(summary = "追溯平台副本的发布版本")
    @GetMapping("/copies/{id}/trace")
    @PreAuthorize(PLATFORM)
    public Result<Trace> platformTrace(@PathVariable @Positive long id) {
        return Result.success(platform.trace(id));
    }
}
