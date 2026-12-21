package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.ai.agent.schedule.AutomationCenterService;
import com.forge.modules.ai.dto.agent.AutomationCenter.Page;
import com.forge.modules.ai.dto.agent.AutomationCenter.Query;
import com.forge.modules.ai.dto.agent.AutomationCenter.Settings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 自动化中心只提供计划查询，创建、执行、重试与审批均由原服务按来源独立授权。 */
@Tag(name = "AI 自动化中心")
@RestController
@RequestMapping("/ai/automation")
@RequiredArgsConstructor
public class AutomationCenterController {
    private final AutomationCenterService service;

    /** 按当前登录权限合并计划。中心查询权不授予定时任务或岗位访问权。 */
    @GetMapping("/list")
    @Operation(summary = "分页查询自动化计划")
    @PreAuthorize("hasAuthority('ai:automation:query')")
    public Result<Page> list(@Valid Query query) {
        return Result.success(service.page(query));
    }

    /** 仅编辑时按需加载定时任务配置，禁止浏览器与代理缓存输入指令。 */
    @GetMapping("/jobs/{id}")
    @Operation(summary = "读取待编辑的定时任务")
    @PreAuthorize("hasAuthority('ai:automation:query') and hasAuthority('ai:agent:job:config')")
    public ResponseEntity<Result<Settings>> settings(@PathVariable long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Result.success(service.settings(id)));
    }
}
