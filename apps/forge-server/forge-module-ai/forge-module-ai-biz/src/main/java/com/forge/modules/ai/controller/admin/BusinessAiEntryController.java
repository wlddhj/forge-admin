package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.service.BusinessAiEntryService;
import com.forge.modules.ai.service.BusinessAiEntryService.Setting;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 将普通办理人的最小状态与管理员的设置快照分开授权。 */
@RestController
@RequestMapping("/ai/business-entry")
@RequiredArgsConstructor
public class BusinessAiEntryController {

    private final BusinessAiEntryService service;

    /** 业务页面仅获取最终标识，不暴露供应商、配置明细和关闭原因。 */
    public record Status(boolean businessAiEnabled) {}

    /** 旧值来自打开设置时的快照，禁止用缺失字段隐式关停全部租户。 */
    public record Change(@NotNull(message = "原开关值不能为空") Boolean expectedEnabled,
                         @NotNull(message = "目标开关值不能为空") Boolean manualEnabled) {}

    /** 登录即可读取，只用于控制入口展示。 */
    @GetMapping("/status")
    @PreAuthorize("isAuthenticated()")
    public Result<Status> status(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(new Status(service.enabled()));
    }

    /** 模型配置页获取各项生效条件。 */
    @GetMapping("/setting")
    @PreAuthorize("hasAuthority('ai:model:query')")
    public Result<Setting> setting(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return Result.success(service.setting());
    }

    /** 记录操作者及开关前后值，旧值冲突时由前端重新读取。 */
    @PutMapping("/setting")
    @PreAuthorize("hasAuthority('ai:model:query') and hasAuthority('ai:model:config')")
    @OperationLog(title = "业务 AI 入口", businessType = OperationLog.BusinessType.UPDATE)
    public Result<Setting> update(@Valid @RequestBody Change change) {
        return Result.success(service.update(change.expectedEnabled(), change.manualEnabled()));
    }
}
