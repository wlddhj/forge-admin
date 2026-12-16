package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.job.AiAgentJobService;
import com.forge.modules.ai.agent.job.JobExecutionQueue;
import com.forge.modules.ai.dto.agent.JobExecution;
import com.forge.modules.ai.entity.AiAgentJob;
import com.forge.modules.ai.entity.AiAgentRun;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * AI Agent 定时任务控制器
 */
@Tag(name = "AI Agent定时任务")
@Validated
@RestController
@RequestMapping("/ai/agent/job")
@RequiredArgsConstructor
public class AiAgentJobController {

    private static final String QUERY = "hasAuthority('ai:agent:query')";
    private static final String EXECUTE = QUERY + " and hasAuthority('ai:agent:job:run')";
    private final AiAgentJobService agentJobService;
    private final JobExecutionQueue executions;

    /** 仅查询当前租户的通用任务。 */
    @Operation(summary = "任务分页列表")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<Map<String, Object>> list(@RequestParam(required = false) String jobName,
                                            @RequestParam(required = false) String agentCode,
                                            @RequestParam(required = false) Integer status,
                                            @RequestParam(defaultValue = "1") int pageNum,
                                            @RequestParam(defaultValue = "10") int pageSize) {
        return Result.success(agentJobService.pageJobs(jobName, agentCode, status, pageNum, pageSize));
    }

    /** 保存新任务并创建联动的 Quartz 计划。 */
    @Operation(summary = "新增任务")
    @PostMapping
    @PreAuthorize("hasAuthority('ai:agent:job:config')")
    @OperationLog(title = "AI Agent任务", businessType = OperationLog.BusinessType.INSERT, isSaveRequestData = false)
    public Result<Void> add(@RequestBody AiAgentJob job) {
        agentJobService.addJob(job);
        return Result.success();
    }

    /** 只允许编辑没有排队和在途执行的任务。 */
    @Operation(summary = "更新任务")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ai:agent:job:config')")
    @OperationLog(title = "AI Agent任务", businessType = OperationLog.BusinessType.UPDATE, isSaveRequestData = false)
    public Result<Void> update(@PathVariable Long id, @RequestBody AiAgentJob job) {
        agentJobService.updateJob(id, job);
        return Result.success();
    }

    /** 关停时取消未启动的周期尝试，已启动的任务需要单独取消。 */
    @Operation(summary = "启停任务")
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('ai:agent:job:config')")
    @OperationLog(title = "AI Agent任务", businessType = OperationLog.BusinessType.UPDATE, isSaveRequestData = false)
    public Result<Void> changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        agentJobService.changeStatus(id, status);
        return Result.success();
    }

    /** 仅允许删除空闲任务，保留已完成的运行历史。 */
    @Operation(summary = "删除任务")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('ai:agent:job:config')")
    @OperationLog(title = "AI Agent任务", businessType = OperationLog.BusinessType.DELETE)
    public Result<Void> delete(@PathVariable Long id) {
        agentJobService.deleteJob(id);
        return Result.success();
    }

    /** 兼容原同步接口，结果正文不进入操作审计。 */
    @Operation(summary = "立即执行一次")
    @PostMapping("/{id}/run")
    @PreAuthorize("hasAuthority('ai:agent:job:run')")
    @OperationLog(title = "AI Agent任务执行", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<AiAgentRun> run(@PathVariable Long id) {
        return Result.success(agentJobService.runOnce(id));
    }

    /** 分页查看本人所在租户的任务执行摘要，不返回指令、回答和发起人。 */
    @Operation(summary = "任务执行记录")
    @GetMapping("/{id}/executions")
    @PreAuthorize(QUERY)
    public Result<PageResult<JobExecution>> history(@PathVariable long id,
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(executions.history(id, pageNum, pageSize));
    }

    /** 管理端异步触发，返回本窗口的执行编号。 */
    @Operation(summary = "提交任务执行")
    @PostMapping("/{id}/executions")
    @PreAuthorize(EXECUTE)
    @OperationLog(title = "提交 Agent 任务", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> submit(@PathVariable long id) {
        return Result.success(executions.submit(id, null));
    }

    /** 对原任务下的失败尝试产生唯一后继，按最新配置运行。 */
    @Operation(summary = "重试失败任务")
    @PostMapping("/{id}/executions/{executionId}/retry")
    @PreAuthorize(EXECUTE)
    @OperationLog(title = "重试 Agent 任务", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> retry(@PathVariable long id, @PathVariable long executionId) {
        return Result.success(executions.submit(id, executionId));
    }

    /** 取消本次尝试，不能代替审批或撤销已经发生的外部调用。 */
    @Operation(summary = "取消任务执行")
    @PostMapping("/{id}/executions/{executionId}/cancel")
    @PreAuthorize(EXECUTE)
    @OperationLog(title = "取消 Agent 任务", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> cancel(@PathVariable long id, @PathVariable long executionId) {
        executions.cancel(id, executionId);
        return Result.success();
    }
}
