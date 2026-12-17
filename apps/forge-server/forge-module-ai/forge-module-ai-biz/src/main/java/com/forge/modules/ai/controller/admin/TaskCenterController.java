package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.ai.agent.task.TaskCenterService;
import com.forge.modules.ai.agent.task.TaskDetailService;
import com.forge.modules.ai.agent.task.TaskDetailStream;
import com.forge.modules.ai.dto.agent.TaskCenter.Page;
import com.forge.modules.ai.dto.agent.TaskCenter.Source;
import com.forge.modules.ai.dto.agent.TaskDetail.Snapshot;
import com.forge.modules.ai.dto.agent.TaskCenter.Query;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.bind.annotation.RestController;

/** 仅提供当前租户的任务摘要和办理入口，结果读取及操作继续由原服务授权。 */
@Tag(name = "AI 任务中心")
@RestController
@RequestMapping("/ai/task-center")
@RequiredArgsConstructor
public class TaskCenterController {
    private final TaskCenterService service;
    private final TaskDetailService details;
    private final TaskDetailStream stream;

    /** 首次查看、手动刷新及断线补读共用此入口。游标失效时返回最新可见窗口。 */
    @Operation(summary = "查询任务详情和时间线")
    @GetMapping("/{source}/{id}")
    @PreAuthorize("hasAuthority('ai:task-center:query')")
    public ResponseEntity<Result<Snapshot>> detail(@PathVariable Source source, @PathVariable long id,
                                                    @RequestParam(defaultValue = "") String after) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(details.read(source, id, after)));
    }

    /** 沿用登录请求头订阅，代理不得缓存或缓冲任务进度。 */
    @Operation(summary = "订阅单个任务的实时进度")
    @PostMapping(value = "/{source}/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('ai:task-center:query')")
    public SseEmitter stream(@PathVariable Source source, @PathVariable long id,
                             @RequestParam(defaultValue = "") String after, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        return stream.open(source, id, after);
    }

    /** 同时返回六个视图的筛选计数和指定视图的一页记录。 */
    @Operation(summary = "查询本人可见的任务与待办")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('ai:task-center:query')")
    public Result<Page> list(@Valid Query query) {
        return Result.success(service.page(query));
    }
}
