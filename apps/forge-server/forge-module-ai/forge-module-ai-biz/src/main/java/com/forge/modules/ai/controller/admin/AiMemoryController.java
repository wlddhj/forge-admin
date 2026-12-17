package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.memory.MemoryService;
import com.forge.modules.ai.dto.agent.MemoryDtos.Activity;
import com.forge.modules.ai.dto.agent.MemoryDtos.Entry;
import com.forge.modules.ai.dto.agent.MemoryDtos.Save;
import com.forge.modules.ai.dto.agent.MemoryDtos.Setting;
import com.forge.modules.ai.dto.agent.MemoryDtos.Suggestion;
import com.forge.modules.ai.dto.agent.MemoryDtos.Toggle;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 本人长期记忆管理。写操作日志不记录请求与响应，避免原文在日志中留存。 */
@Validated
@Tag(name = "长期记忆")
@RestController
@RequestMapping("/ai/memory")
@RequiredArgsConstructor
public class AiMemoryController {
    private static final String USE = "hasAuthority('ai:memory:use')";
    private static final String WRITE = USE + " and (#scope == 'PERSONAL' or hasAuthority('ai:memory:publish'))";
    private final MemoryService service;

    /** 查询本人的召回选择，默认关闭。 */
    @Operation(summary = "查看记忆设置")
    @GetMapping("/setting")
    @PreAuthorize(USE)
    public Result<Setting> setting() {
        return Result.success(service.setting());
    }

    /** 显式开启或退出召回，保留已保存的条目。 */
    @Operation(summary = "变更记忆设置")
    @PutMapping("/setting")
    @PreAuthorize(USE)
    @OperationLog(title = "长期记忆开关", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Setting> toggle(@Valid @RequestBody Toggle input) {
        return Result.success(service.toggle(input));
    }

    /** 按作用域查看当前账号可管理或可用的条目，含已过期内容。 */
    @Operation(summary = "长期记忆列表")
    @GetMapping("/list")
    @PreAuthorize(USE)
    public Result<PageResult<Entry>> list(@RequestParam String scope, @RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(service.list(scope, pageNum, pageSize));
    }

    /** 只查询本人的采纳和使用记录。 */
    @Operation(summary = "个人记忆历史")
    @GetMapping("/history")
    @PreAuthorize(USE)
    public Result<PageResult<Activity>> history(@RequestParam(defaultValue = "1") @Min(1) long pageNum,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(1000) long pageSize) {
        return Result.success(service.history(pageNum, pageSize));
    }

    /** 仅接收来源运行编号，返回可编辑建议。生成不保存记忆，也不更改召回开关。 */
    @Operation(summary = "从本轮问答提取个人偏好和触发词")
    @PostMapping("/suggest/{runId}")
    @PreAuthorize(USE + " and hasAuthority('ai:agent:run')")
    @OperationLog(title = "提取个人偏好建议", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Suggestion> suggest(@PathVariable @Positive long runId) {
        return Result.success(service.suggest(runId));
    }

    /** 普通对话按回复主键提取。读取原问答与发起模型调用分别要求查询和发送权限。 */
    @Operation(summary = "从普通对话回复提取个人偏好和触发词")
    @PostMapping("/suggest/reply/{replyId}")
    @PreAuthorize(USE + " and hasAuthority('ai:chat:query') and hasAuthority('ai:chat:create')")
    @OperationLog(title = "从普通对话提取个人偏好", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Suggestion> suggestReply(@PathVariable @Positive long replyId) {
        return Result.success(service.suggestReply(replyId));
    }

    /** 确认新的个人偏好或发布一条租户事实。 */
    @Operation(summary = "确认保存记忆")
    @PostMapping("/{scope}")
    @PreAuthorize(WRITE)
    @OperationLog(title = "确认记忆", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> create(@PathVariable @Pattern(regexp = "PERSONAL|TENANT") String scope,
                               @Valid @RequestBody Save input) {
        return Result.success(service.save(scope, null, input));
    }

    /** 纠错时引用现有版本，不能改变个人归属或扩大可见范围。 */
    @Operation(summary = "修正记忆")
    @PutMapping("/{scope}/{id}")
    @PreAuthorize(WRITE)
    @OperationLog(title = "修正记忆", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> update(@PathVariable @Pattern(regexp = "PERSONAL|TENANT") String scope,
                               @PathVariable @Positive long id, @Valid @RequestBody Save input) {
        return Result.success(service.save(scope, id, input));
    }

    /** 删除后停止在新请求和未完成的审批恢复中使用。 */
    @Operation(summary = "删除记忆")
    @DeleteMapping("/{scope}/{id}")
    @PreAuthorize(WRITE)
    @OperationLog(title = "删除记忆", businessType = OperationLog.BusinessType.DELETE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> remove(@PathVariable @Pattern(regexp = "PERSONAL|TENANT") String scope,
                               @PathVariable @Positive long id, @RequestParam @Positive int revision) {
        service.remove(scope, id, revision);
        return Result.success();
    }
}
