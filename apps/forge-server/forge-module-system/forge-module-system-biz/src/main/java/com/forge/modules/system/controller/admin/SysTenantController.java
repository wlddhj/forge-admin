package com.forge.modules.system.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RepeatSubmit;
import com.forge.modules.system.dto.tenant.TenantQueryRequest;
import com.forge.modules.system.dto.tenant.TenantRequest;
import com.forge.modules.system.dto.tenant.TenantResponse;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.SysTenantService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 租户管理控制器。除公开开关外，跨租户操作同时校验平台身份与接口权限。
 *
 * @author standadmin
 */
@Tag(name = "租户管理")
@RestController
@RequestMapping("/system/tenant")
@RequiredArgsConstructor
public class SysTenantController {

    private final SysTenantService tenantService;
    private final TenantProperties tenantProperties;

    /** 查询多租户是否启用（公共接口，前端登录页与头部用）。 */
    @Operation(summary = "查询多租户是否启用（公共接口，前端登录页与头部用）")
    @GetMapping("/public/enabled")
    public Result<Map<String, Object>> publicEnabled() {
        return Result.success(Map.of("enabled", Boolean.TRUE.equals(tenantProperties.getEnable())));
    }

    /** 分页查询租户。 */
    @Operation(summary = "分页查询租户")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('system:tenant:list')")
    public Result<PageResult<TenantResponse>> list(TenantQueryRequest request) {
        AdminAccess.requirePlatform();
        Page<TenantResponse> page = tenantService.pageTenants(request);
        PageResult<TenantResponse> result = PageResult.of(
                page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()
        );
        return Result.success(result);
    }

    /** 获取租户详情。 */
    @Operation(summary = "获取租户详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('system:tenant:list')")
    public Result<TenantResponse> getInfo(@PathVariable Long id) {
        AdminAccess.requirePlatform();
        return Result.success(tenantService.getTenantDetail(id));
    }

    /** 新增租户并返回一次性初始密码。日志禁止记录携带密码的请求与响应。 */
    @Operation(summary = "新增租户（自动生成租户管理员账号）")
    @PostMapping
    @PreAuthorize("hasAuthority('system:tenant:add')")
    @OperationLog(title = "租户管理", businessType = OperationLog.BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @RepeatSubmit
    public Result<TenantResponse> add(@Valid @RequestBody TenantRequest request) {
        AdminAccess.requirePlatform();
        TenantContextHolder.setIgnore(true);
        try {
            // 返回包含初始管理员明文密码（前端务必展示并提示用户保存）
            return Result.success(tenantService.addTenant(request));
        } finally {
            TenantContextHolder.setIgnore(false);
        }
    }

    /** 更新租户。 */
    @Operation(summary = "更新租户")
    @PutMapping
    @PreAuthorize("hasAuthority('system:tenant:update')")
    @OperationLog(title = "租户管理", businessType = OperationLog.BusinessType.UPDATE, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> edit(@Valid @RequestBody TenantRequest request) {
        AdminAccess.requirePlatform();
        TenantContextHolder.setIgnore(true);
        try {
            tenantService.updateTenant(request);
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        return Result.success();
    }

    /** 删除租户。 */
    @Operation(summary = "删除租户")
    @DeleteMapping("/{ids}")
    @PreAuthorize("hasAuthority('system:tenant:delete')")
    @OperationLog(title = "租户管理", businessType = OperationLog.BusinessType.DELETE)
    @RepeatSubmit
    public Result<Void> delete(@PathVariable List<Long> ids) {
        AdminAccess.requirePlatform();
        TenantContextHolder.setIgnore(true);
        try {
            tenantService.deleteTenants(ids);
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        return Result.success();
    }

    /** 更新租户状态。 */
    @Operation(summary = "更新租户状态")
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('system:tenant:update')")
    @OperationLog(title = "租户管理", businessType = OperationLog.BusinessType.UPDATE)
    @RepeatSubmit
    public Result<Void> changeStatus(@PathVariable Long id, @RequestParam Integer status) {
        AdminAccess.requirePlatform();
        TenantContextHolder.setIgnore(true);
        try {
            tenantService.changeStatus(id, status);
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        return Result.success();
    }
}
