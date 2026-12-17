package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.ai.agent.task.TaskCenterService;
import com.forge.modules.ai.dto.agent.TaskCenter.Page;
import com.forge.modules.ai.dto.agent.TaskCenter.Query;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 仅提供当前租户的任务摘要和办理入口，结果读取及操作继续由原服务授权。 */
@Tag(name = "AI 任务中心")
@RestController
@RequestMapping("/ai/task-center")
@RequiredArgsConstructor
public class TaskCenterController {
    private final TaskCenterService service;

    /** 同时返回六个视图的筛选计数和指定视图的一页记录。 */
    @Operation(summary = "查询本人可见的任务与待办")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('ai:task-center:query')")
    public Result<Page> list(@Valid Query query) {
        return Result.success(service.page(query));
    }
}
