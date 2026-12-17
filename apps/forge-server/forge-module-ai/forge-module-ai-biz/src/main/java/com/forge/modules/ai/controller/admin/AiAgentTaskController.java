package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 共用后台任务接口，业务权限由已注册的任务定义按范围校验。 */
@Tag(name = "Agent 后台任务")
@RestController
@RequestMapping("/ai/agent/task")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class AiAgentTaskController {
    private final AgentTaskRuntime tasks;

    /** 查询本人在业务范围内的近期任务，可精确筛选对象键。 */
    @Operation(summary = "查询本人的 Agent 后台任务")
    @GetMapping("/list")
    public Result<List<AgentTaskRuntime.View>> list(@RequestParam String type, @RequestParam String scope,
                                                   @RequestParam(required = false) String subject) {
        return Result.success(tasks.list(type, scope, subject));
    }

    /** 按业务类型和原编号定位本人任务，完整结果仍通过原结果接口读取。 */
    @Operation(summary = "定位本人的业务任务")
    @GetMapping("/{id}")
    public Result<AgentTaskRuntime.View> get(@PathVariable Long id, @RequestParam String type) {
        return Result.success(tasks.get(id, type));
    }

    /** 失败任务回到同一队列，从最后保存的位置继续处理。 */
    @Operation(summary = "重试 Agent 后台任务")
    @OperationLog(title = "重试 Agent 后台任务", businessType = OperationLog.BusinessType.UPDATE, isSaveResponseData = false)
    @PostMapping("/{id}/retry")
    public Result<AgentTaskRuntime.View> retry(@PathVariable Long id) {
        return Result.success(tasks.retry(id, null, null));
    }

    /** 由任务定义复核业务权限并原子撤销当前执行权。 */
    @Operation(summary = "取消 Agent 后台任务")
    @OperationLog(title = "取消 Agent 后台任务", businessType = OperationLog.BusinessType.UPDATE, isSaveResponseData = false)
    @PostMapping("/{id}/cancel")
    public Result<AgentTaskRuntime.View> cancel(@PathVariable Long id) {
        return Result.success(tasks.cancel(id));
    }

    /** 读取本人任务的最终业务结果，禁止缓存。 */
    @Operation(summary = "查看 Agent 后台任务结果")
    @GetMapping("/{id}/result")
    public ResponseEntity<Result<Object>> result(@PathVariable Long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(tasks.result(id, null)));
    }
}
