package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.application.ApplicationService;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Directory;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Favorite;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Visit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 应用中心仅导航和维护本人偏好，所有业务操作仍在原业务入口执行。 */
@Tag(name = "AI 应用中心")
@RestController
@RequestMapping("/ai/application")
@RequiredArgsConstructor
public class AiApplicationController {
    private static final String ACCESS = "hasAuthority('ai:application:query')";
    private final ApplicationService service;

    /** 查询当前用户在操作租户内可用的目录，收藏和最近使用也经过相同授权过滤。 */
    @Operation(summary = "查询可用应用")
    @GetMapping("/list")
    @PreAuthorize(ACCESS)
    public Result<Directory> list() {
        return Result.success(service.directory());
    }

    /** 收藏或取消收藏一个可用应用，不影响首页菜单收藏。 */
    @Operation(summary = "设置本人应用收藏")
    @PutMapping("/favorite")
    @PreAuthorize(ACCESS)
    @OperationLog(title = "设置应用收藏", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> favorite(@Valid @RequestBody Favorite request) {
        service.favorite(request.key(), request.favorite());
        return Result.success();
    }

    /** 登记本人已进入的应用，目标失效时与不存在的入口统一返回 404。 */
    @Operation(summary = "记录最近使用的应用")
    @PostMapping("/visit")
    @PreAuthorize(ACCESS)
    @OperationLog(title = "登记应用访问", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> visit(@Valid @RequestBody Visit request) {
        service.visit(request.key());
        return Result.success();
    }
}
