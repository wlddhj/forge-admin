package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.evaluation.EvaluationReports;
import com.forge.modules.ai.agent.evaluation.EvaluationRollouts;
import com.forge.modules.ai.agent.evaluation.EvaluationRollouts.Action;
import com.forge.modules.ai.agent.evaluation.EvaluationService;
import com.forge.modules.ai.agent.evaluation.EvaluationSources;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.dto.agent.Evaluation.Batch;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Generate;
import com.forge.modules.ai.dto.agent.Evaluation.ImportOptions;
import com.forge.modules.ai.dto.agent.Evaluation.JudgeRequest;
import com.forge.modules.ai.dto.agent.Evaluation.Judgment;
import com.forge.modules.ai.dto.agent.Evaluation.Options;
import com.forge.modules.ai.dto.agent.Evaluation.Page;
import com.forge.modules.ai.dto.agent.Evaluation.Pilot;
import com.forge.modules.ai.dto.agent.Evaluation.Report;
import com.forge.modules.ai.dto.agent.Evaluation.Review;
import com.forge.modules.ai.dto.agent.Evaluation.Save;
import com.forge.modules.ai.dto.agent.Evaluation.SetRow;
import com.forge.modules.ai.dto.agent.Evaluation.Start;
import com.forge.modules.ai.dto.agent.Evaluation.Ticket;
import com.forge.modules.ai.service.EvaluationAssistant;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 评测入口分离维护、运行、复核、查看、导出、发布权限，操作日志不复制样本或模型输出。 */
@Tag(name = "AI 评测中心")
@RestController
@RequiredArgsConstructor
@RequestMapping("/ai/evaluation")
public class AiEvaluationController {
    private final EvaluationService service;
    private final EvaluationReports reports;
    private final EvaluationRollouts rollouts;
    private final EvaluationSources sources;
    private final EvaluationAssistant assistant;

    /** 从业务运行进入时，只提供已授权的目标场景与固定提示。 */
    @Operation(summary = "定位运行对应的评测场景")
    @GetMapping("/sources/{runId}")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:edit') and hasAuthority('ai:agent:query')")
    public Result<ImportOptions> source(@PathVariable long runId) {
        return Result.success(sources.options(runId));
    }

    /** 一次调用仅返回一条候选。正式保存仍需用户核对和独立提交。 */
    @Operation(summary = "生成评测样本候选")
    @PostMapping("/samples/generate")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:run') "
            + "and hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run') "
            + "and hasAuthority('ai:agent:trial') and hasAuthority('ai:evaluation:edit')")
    @OperationLog(title = "生成评测样本候选", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Sample> generate(@Valid @RequestBody Generate request) {
        return Result.success(assistant.generate(request));
    }

    /** 仅报告复核人员能请求裁判，另需模型试跑权限。 */
    @Operation(summary = "获取 AI 裁判参考意见")
    @PostMapping("/batches/{id}/items/{itemId}/judge")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:run') "
            + "and hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run') "
            + "and hasAuthority('ai:agent:trial') and hasAuthority('ai:evaluation:report') and hasAuthority('ai:evaluation:review')")
    @OperationLog(title = "AI 裁判辅助复核", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Judgment> judge(@PathVariable long id, @PathVariable long itemId, @Valid @RequestBody JudgeRequest request) {
        return Result.success(assistant.judge(id, itemId, request));
    }

    /** 按当前部署和启用状态返回业务场景，供有权维护评测集的用户选用。 */
    @Operation(summary = "查询可用评测场景和示例")
    @GetMapping("/scenarios")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:edit')")
    public Result<List<EvaluationScenario>> scenarios() {
        return Result.success(service.scenarios());
    }

    /** 查看评测集版本目录。 */
    @Operation(summary = "查看评测集版本目录")
    @GetMapping("/sets")
    @PreAuthorize("hasAuthority('ai:evaluation:query')")
    public Result<Page<SetRow>> sets(@RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize) {
        return Result.success(reports.sets(pageNum, pageSize));
    }

    /** 查看评测集原始样本。 */
    @Operation(summary = "查看评测集原始样本")
    @GetMapping("/sets/{id}")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:edit')")
    public Result<Dataset> dataset(@PathVariable long id) {
        return Result.success(reports.dataset(id));
    }

    /** 保存评测集新版本。 */
    @Operation(summary = "保存评测集新版本")
    @PostMapping("/sets")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:edit')")
    @OperationLog(title = "保存评测集新版本", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> save(@Valid @RequestBody Save request) {
        return Result.success(service.save(request));
    }

    /** 查询可选评测配置。 */
    @Operation(summary = "查询可选评测配置")
    @GetMapping("/options")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:run') "
            + "and hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run') "
            + "and hasAuthority('ai:agent:trial')")
    public Result<Options> options() {
        return Result.success(service.options());
    }

    /** 发起单因素对照评测。 */
    @Operation(summary = "发起单因素对照评测")
    @PostMapping("/batches")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:run') "
            + "and hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run') "
            + "and hasAuthority('ai:agent:trial')")
    @OperationLog(title = "发起单因素对照评测", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Ticket> start(@Valid @RequestBody Start request) {
        return Result.success(service.start(request));
    }

    /** 按原指纹重跑评测。 */
    @Operation(summary = "按原指纹重跑评测")
    @PostMapping("/batches/{id}/rerun")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:run') and hasAuthority('ai:agent:query') "
            + "and hasAuthority('ai:agent:run') and hasAuthority('ai:agent:trial')")
    @OperationLog(title = "按原指纹重跑评测", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Ticket> rerun(@PathVariable long id) {
        return Result.success(service.rerun(id));
    }

    /** 按试点或发布状态筛选本租户批次，未指定时包含全部历史记录。 */
    @Operation(summary = "查询评测批次和进度")
    @GetMapping("/batches")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report')")
    public Result<Page<Batch>> batches(@RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "20") int pageSize, @RequestParam(required = false) String pilotState) {
        return Result.success(reports.batches(pageNum, pageSize, pilotState));
    }

    /** 查看评测报告与历史趋势。 */
    @Operation(summary = "查看评测报告与历史趋势")
    @GetMapping("/batches/{id}")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report')")
    public Result<Report> report(@PathVariable long id) {
        return Result.success(reports.report(id));
    }

    /** 导出评测报告。 */
    @Operation(summary = "导出评测报告")
    @PostMapping("/batches/{id}/export")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:export')")
    @OperationLog(title = "导出评测报告", businessType = OperationLog.BusinessType.EXPORT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Report> export(@PathVariable long id) {
        return Result.success(reports.report(id));
    }

    /** 人工复核单侧结果。 */
    @Operation(summary = "人工复核单侧结果")
    @PostMapping("/batches/{id}/items/{itemId}/review")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:review')")
    @OperationLog(title = "人工复核单侧结果", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> review(@PathVariable long id, @PathVariable long itemId, @Valid @RequestBody Review request) {
        service.review(id, itemId, request);
        return Result.success();
    }

    /** 确认当前租户试点。 */
    @Operation(summary = "确认当前租户试点")
    @PostMapping("/batches/{id}/pilot")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:publish') and hasAuthority('ai:agent:query')")
    @OperationLog(title = "确认当前租户试点", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> pilot(@PathVariable long id, @Valid @RequestBody Pilot request) {
        rollouts.transition(id, request, Action.START);
        return Result.success();
    }

    /** 回退当前租户试点。 */
    @Operation(summary = "回退当前租户试点")
    @PostMapping("/batches/{id}/rollback")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:publish') and hasAuthority('ai:agent:query')")
    @OperationLog(title = "回退当前租户试点", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> rollback(@PathVariable long id, @Valid @RequestBody Pilot request) {
        rollouts.transition(id, request, Action.ROLLBACK);
        return Result.success();
    }

    /** 正式发布当前租户试点，需要独立发布权限和原目标操作权限。 */
    @Operation(summary = "正式发布当前租户试点")
    @PostMapping("/batches/{id}/release")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:publish') and hasAuthority('ai:evaluation:release') and hasAuthority('ai:agent:query')")
    @OperationLog(title = "正式发布当前租户试点", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> release(@PathVariable long id, @Valid @RequestBody Pilot request) {
        rollouts.transition(id, request, Action.RELEASE);
        return Result.success();
    }

    /** 撤回当前租户的现行正式版，需要独立发布权限和原目标操作权限。 */
    @Operation(summary = "撤回当前租户的现行正式版")
    @PostMapping("/batches/{id}/withdraw")
    @PreAuthorize("hasAuthority('ai:evaluation:query') and hasAuthority('ai:evaluation:report') "
            + "and hasAuthority('ai:evaluation:publish') and hasAuthority('ai:evaluation:release') and hasAuthority('ai:agent:query')")
    @OperationLog(title = "撤回当前租户的现行正式版", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> withdraw(@PathVariable long id, @Valid @RequestBody Pilot request) {
        rollouts.transition(id, request, Action.WITHDRAW);
        return Result.success();
    }
}
