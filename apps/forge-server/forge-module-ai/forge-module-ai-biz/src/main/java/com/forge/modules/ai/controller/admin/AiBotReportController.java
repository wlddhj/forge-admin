package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.bot.BotReportDelivery;
import com.forge.modules.ai.agent.bot.BotReportService;
import com.forge.modules.ai.dto.agent.BotReportDtos.Candidates;
import com.forge.modules.ai.dto.agent.BotReportDtos.Rule;
import com.forge.modules.ai.dto.agent.BotReportDtos.Submit;
import com.forge.modules.ai.dto.agent.BotReportDtos.Summary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** BOT 站内汇报。审批决定统一走人工待办，任何接口都不能直接标记送达。 */
@Validated
@Tag(name = "BOT 汇报")
@RestController
@RequestMapping("/ai/bot")
@RequiredArgsConstructor
public class AiBotReportController {
    private static final String QUERY = "hasAuthority('ai:bot:query')";
    private static final String REPORT = QUERY + " and hasAuthority('ai:bot:report')";
    private static final String EDIT = REPORT + " and hasAuthority('ai:bot:edit') and hasAuthority('ai:bot:toggle')";
    private static final String SUBMIT = REPORT + " and hasAuthority('ai:bot:run') and hasAuthority('ai:agent:run')";
    private static final String RECEIVE = QUERY + " and hasAuthority('ai:bot:receive')";
    private final BotReportService reports;
    private final BotReportDelivery delivery;

    /** 按岗位负责人的可见范围和成员的有效授权分别列出审批、接收候选人。 */
    @Operation(summary = "查询汇报候选成员")
    @GetMapping("/{id}/report-candidates")
    @PreAuthorize(SUBMIT)
    public Result<Candidates> candidates(@PathVariable long id) {
        return Result.success(delivery.candidates(id));
    }

    /** 读取本人岗位的规则和最新岗位版本。 */
    @Operation(summary = "读取周期汇报规则")
    @GetMapping("/{id}/report-rule")
    @PreAuthorize(EDIT)
    public Result<Rule> rule(@PathVariable long id) {
        return Result.success(reports.rule(id));
    }

    /** 在已暂停的岗位上更新周期提审和升级人选。 */
    @Operation(summary = "配置周期汇报与积压升级")
    @PutMapping("/{id}/report-rule")
    @PreAuthorize(EDIT)
    @OperationLog(title = "BOT 汇报规则", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> configure(@PathVariable long id, @Valid @RequestBody Rule input) {
        reports.configure(id, input);
        return Result.success();
    }

    /** 手动提交本人的已验证草稿，幂等返回汇报编号。 */
    @Operation(summary = "从成功巡检提审汇报")
    @PostMapping("/{id}/executions/{execution}/reports")
    @PreAuthorize(SUBMIT)
    @OperationLog(title = "BOT 汇报提审", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> submit(@PathVariable long id, @PathVariable long execution, @Valid @RequestBody Submit input) {
        return Result.success(reports.submit(id, execution, input));
    }

    /** 查询本人发起的汇报和审批进度，不含正文。 */
    @Operation(summary = "我的汇报记录")
    @GetMapping("/reports/outbox")
    @PreAuthorize(REPORT)
    public Result<PageResult<Summary>> outbox(@RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                               @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(reports.page(false, pageNum, pageSize));
    }

    /** 只列出已实际投递给当前用户的汇报。 */
    @Operation(summary = "我的站内收件箱")
    @GetMapping("/reports/inbox")
    @PreAuthorize(RECEIVE)
    public Result<PageResult<Summary>> inbox(@RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                              @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(reports.page(true, pageNum, pageSize));
    }

    /** 按汇报编号复核本人接收资格后取纯文本。 */
    @Operation(summary = "打开收到的汇报")
    @GetMapping("/reports/{id}")
    @PreAuthorize(RECEIVE)
    public Result<String> received(@PathVariable long id) {
        return Result.success(delivery.read(id, false));
    }

    /** 仅原候选人可按审批运行编号预览尚未决定的汇报。 */
    @Operation(summary = "预览待审批汇报")
    @GetMapping("/reports/review/{runId}")
    @PreAuthorize(QUERY + " and hasAuthority('ai:bot:approve')")
    public Result<String> review(@PathVariable long runId) {
        return Result.success(delivery.read(runId, true));
    }
}
