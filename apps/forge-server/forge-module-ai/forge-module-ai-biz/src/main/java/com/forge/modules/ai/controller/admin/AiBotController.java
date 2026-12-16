package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.bot.BotQueue;
import com.forge.modules.ai.agent.bot.BotService;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Job;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Switch;
import com.forge.modules.ai.dto.agent.BotDtos.Template;
import com.forge.modules.ai.dto.agent.BotDtos.Version;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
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

import java.util.List;

/** 只读巡检岗位。配置、运行、调度分权，所有写入口关闭请求和结果正文审计。 */
@Validated
@Tag(name = "BOT 巡检")
@RestController
@RequestMapping("/ai/bot")
@RequiredArgsConstructor
public class AiBotController {
    private static final String QUERY = "hasAuthority('ai:bot:query')";
    private static final String EDIT = QUERY + " and hasAuthority('ai:bot:edit')";
    private static final String TOGGLE = QUERY + " and hasAuthority('ai:bot:toggle')";
    private static final String CANCEL = QUERY + " and hasAuthority('ai:bot:run')";
    private static final String RUN = CANCEL + " and hasAuthority('ai:agent:run')";
    private final BotService service;
    private final BotQueue queue;
    private final BotAccess access;

    /** 部署时注册的只读岗位。 */
    @Operation(summary = "查询岗位模板")
    @GetMapping("/templates")
    @PreAuthorize(QUERY)
    public Result<List<Template>> templates() {
        return Result.success(access.templates());
    }

    /** 按名称和状态分页读取当前租户内本人负责的岗位。 */
    @Operation(summary = "我的巡检岗位")
    @GetMapping("/list")
    @PreAuthorize(QUERY)
    public Result<PageResult<Job>> list(@RequestParam(defaultValue = "") @Size(max = 80) String keyword,
                                        @RequestParam(defaultValue = "") @Size(max = 16) String state,
                                        @RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                        @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(service.list(keyword, state, pageNum, pageSize));
    }

    /** 分页查阅窗口、预算和 Agent 运行关联，不包含草稿。 */
    @Operation(summary = "巡检记录")
    @GetMapping("/{id}/executions")
    @PreAuthorize(QUERY)
    public Result<PageResult<Execution>> history(@PathVariable long id,
                                                 @RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                                 @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(service.history(id, pageNum, pageSize));
    }

    /** 仅允许当前仍有业务查询权的原负责人查阅纯文本草稿。 */
    @Operation(summary = "查看巡检草稿")
    @GetMapping("/{id}/executions/{executionId}/draft")
    @PreAuthorize(RUN)
    public Result<String> draft(@PathVariable long id, @PathVariable long executionId) {
        return Result.success(service.draft(id, executionId));
    }

    /** 新增本人岗位，默认暂停。 */
    @Operation(summary = "新增本人岗位，默认暂停")
    @PostMapping
    @PreAuthorize(EDIT)
    @OperationLog(title = "BOT 新增本人岗位，默认暂停", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> create(@Valid @RequestBody Settings request) {
        return Result.success(service.save(null, request));
    }

    /** 编辑已暂停的本人岗位。 */
    @Operation(summary = "编辑已暂停的本人岗位")
    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    @OperationLog(title = "BOT 编辑已暂停的本人岗位", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> update(@PathVariable long id, @Valid @RequestBody Settings request) {
        return Result.success(service.save(id, request));
    }

    /** 启用或暂停周期巡检。 */
    @Operation(summary = "启用或暂停周期巡检")
    @PutMapping("/{id}/schedule")
    @PreAuthorize(TOGGLE)
    @OperationLog(title = "BOT 启用或暂停周期巡检", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> toggle(@PathVariable long id, @Valid @RequestBody Switch request) {
        queue.toggle(id, request.revision(), request.enabled());
        return Result.success();
    }

    /** 提交只读试跑，返回尝试编号。 */
    @Operation(summary = "提交只读试跑，返回尝试编号")
    @PostMapping("/{id}/trial")
    @PreAuthorize(RUN)
    @OperationLog(title = "BOT 提交只读试跑，返回尝试编号", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> trial(@PathVariable long id, @Valid @RequestBody Version request) {
        return Result.success(queue.manual(id, request.revision(), null));
    }

    /** 按原窗口重试失败巡检。 */
    @Operation(summary = "按原窗口重试失败巡检")
    @PostMapping("/{id}/executions/{executionId}/retry")
    @PreAuthorize(RUN)
    @OperationLog(title = "BOT 按原窗口重试失败巡检", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> retry(@PathVariable long id, @PathVariable long executionId,
                              @Valid @RequestBody Version request) {
        return Result.success(queue.manual(id, request.revision(), executionId));
    }

    /** 取消排队或在途巡检。 */
    @Operation(summary = "取消排队或在途巡检")
    @PostMapping("/{id}/executions/{executionId}/cancel")
    @PreAuthorize(CANCEL)
    @OperationLog(title = "BOT 取消排队或在途巡检", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> cancel(@PathVariable long id, @PathVariable long executionId) {
        queue.cancel(id, executionId);
        return Result.success();
    }
}
