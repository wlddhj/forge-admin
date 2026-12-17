package com.forge.modules.system.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RepeatSubmit;
import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.web.utils.ExcelUtils;
import com.forge.modules.system.dto.user.*;
import com.forge.modules.system.service.PermissionDiagnosisService;
import com.forge.modules.system.service.SysUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.List;

/**
 * 用户控制器
 *
 * @author standadmin
 */
@Tag(name = "用户管理")
@RestController
@RequestMapping("/system/user")
@RequiredArgsConstructor
public class SysUserController {

    private final SysUserService sysUserService;
    private final PermissionDiagnosisService diagnosis;

    /** 指定用户的实时权限和来源。诊断正文不进入通用请求日志。 */
    @Operation(summary = "诊断用户权限")
    @GetMapping("/{id}/permission-diagnosis")
    @PreAuthorize("hasAuthority('system:user:query') and hasAuthority('system:user:diagnose')")
    @OperationLog(title = "用户权限诊断", isSaveRequestData = false, isSaveResponseData = false)
    public Result<PermissionDiagnosisResponse> diagnose(@PathVariable Long id) {
        return Result.success(diagnosis.diagnose(id));
    }

    /** 单账号退出历史兼容模式，预期角色与当前不符时要求重新核对。 */
    @Operation(summary = "将历史管理员转换为角色授权账号")
    @PutMapping("/{id}/retire-legacy")
    @PreAuthorize("hasAuthority('system:user:query') and hasAuthority('system:user:diagnose') and hasAuthority('system:user:edit')")
    @OperationLog(title = "历史管理员转换", businessType = OperationLog.BusinessType.GRANT, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> retireLegacy(@PathVariable Long id, @RequestParam boolean expectedTenantAdminRole) {
        diagnosis.retireLegacy(id, expectedTenantAdminRole);
        return Result.success();
    }

    @Operation(summary = "分页查询用户")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('system:user:list')")
    public Result<PageResult<UserResponse>> list(UserQueryRequest request) {
        Page<UserResponse> page = sysUserService.pageUsers(request);
        PageResult<UserResponse> result = PageResult.of(
                page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize()
        );
        return Result.success(result);
    }

    @Operation(summary = "获取用户详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('system:user:query')")
    public Result<UserResponse> getInfo(@PathVariable Long id) {
        return Result.success(sysUserService.getUserDetail(id));
    }

    @Operation(summary = "新增用户")
    @PostMapping
    @PreAuthorize("hasAuthority('system:user:add')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.INSERT, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> add(@Valid @RequestBody UserRequest request) {
        sysUserService.addUser(request);
        return Result.success();
    }

    @Operation(summary = "更新用户")
    @PutMapping
    @PreAuthorize("hasAuthority('system:user:edit')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.UPDATE, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> edit(@Valid @RequestBody UserRequest request) {
        sysUserService.updateUser(request);
        return Result.success();
    }

    @Operation(summary = "删除用户")
    @DeleteMapping("/{ids}")
    @PreAuthorize("hasAuthority('system:user:delete')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.DELETE)
    @RepeatSubmit
    public Result<Void> delete(@PathVariable List<Long> ids) {
        sysUserService.deleteUsers(ids);
        return Result.success();
    }

    @Operation(summary = "导出用户")
    @GetMapping("/export")
    @PreAuthorize("hasAuthority('system:user:export')")
    public void export(UserQueryRequest request, HttpServletResponse response) {
        List<UserExport> list = sysUserService.getExportList(request);
        ExcelUtils.export(response, "用户列表", "用户数据", UserExport.class, list);
    }

    @Operation(summary = "下载导入模板")
    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('system:user:import')")
    public void importTemplate(HttpServletResponse response) {
        List<UserImportDTO> list = Arrays.asList(
                new UserImportDTO() {{
                    setUsername("zhangsan");
                    setNickname("张三");
                    setPhone("13800138000");
                    setEmail("zhangsan@example.com");
                    setDeptId(1L);
                    setStatus(1);
                }},
                new UserImportDTO() {{
                    setUsername("lisi");
                    setNickname("李四");
                    setPhone("13900139000");
                    setEmail("lisi@example.com");
                    setDeptId(2L);
                    setStatus(1);
                }}
        );
        ExcelUtils.export(response, "用户导入模板", "用户列表", UserImportDTO.class, list);
    }

    @Operation(summary = "导入用户")
    @PostMapping("/import")
    @PreAuthorize("hasAuthority('system:user:import')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.IMPORT,
            isSaveRequestData = false, isSaveResponseData = false)
    @RepeatSubmit(interval = 10)
    public Result<UserImportResultDTO> importExcel(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "updateSupport", required = false, defaultValue = "false") Boolean updateSupport
    ) {
        List<UserImportDTO> list = ExcelUtils.read(file, UserImportDTO.class);
        return Result.success(sysUserService.importUsers(list, updateSupport));
    }

    @Operation(summary = "更新用户状态")
    @PutMapping("/{id}/status")
    @PreAuthorize("hasAuthority('system:user:edit')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.UPDATE)
    @RepeatSubmit
    public Result<Void> updateStatus(@PathVariable Long id, @RequestParam Integer status) {
        sysUserService.updateStatus(id, status);
        return Result.success();
    }

    @Operation(summary = "重置密码（返回随机密码，仅本次展示）")
    @PutMapping("/{id}/reset-password")
    @PreAuthorize("hasAuthority('system:user:resetPwd')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.UPDATE, isSaveResponseData = false)
    @RepeatSubmit
    public Result<String> resetPassword(@PathVariable Long id) {
        String randomPassword = sysUserService.resetPassword(id);
        return Result.success(randomPassword);
    }

    @Operation(summary = "解锁用户（清除登录锁定状态）")
    @PutMapping("/{id}/unlock")
    @PreAuthorize("hasAuthority('system:user:unlock')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.UPDATE)
    @RepeatSubmit
    public Result<Void> unlock(@PathVariable Long id) {
        sysUserService.unlock(id);
        return Result.success();
    }

    /** 选人控件使用，仅返回数据范围内启用用户的 ID 和昵称。 */
    @Operation(summary = "获取可见用户简单列表")
    @GetMapping("/simple-list")
    public Result<List<UserSimpleResponse>> simpleList() {
        return Result.success(sysUserService.getAllUsersSimple());
    }

    /** 角色回显和详情使用同一用户范围。 */
    @Operation(summary = "获取用户角色ID列表")
    @GetMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('system:user:query')")
    public Result<List<Long>> getUserRoles(@PathVariable Long id) {
        return Result.success(sysUserService.getUserRoleIds(id));
    }

    @Operation(summary = "分配用户角色（覆盖式）")
    @PutMapping("/{id}/roles")
    @PreAuthorize("hasAuthority('system:user:edit')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.GRANT, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> assignRoles(@PathVariable Long id, @RequestBody List<Long> roleIds) {
        sysUserService.assignUserRoles(id, roleIds);
        return Result.success();
    }

    @Operation(summary = "批量分配用户角色（覆盖式）")
    @PutMapping("/batch-assign-roles")
    @PreAuthorize("hasAuthority('system:user:edit')")
    @OperationLog(title = "用户管理", businessType = OperationLog.BusinessType.GRANT, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> batchAssignRoles(@Valid @RequestBody UserRoleAssignRequest request) {
        sysUserService.batchAssignUserRoles(request);
        return Result.success();
    }

    // ==================== 个人中心 ====================

    @Operation(summary = "更新个人资料")
    @PutMapping("/profile")
    @RepeatSubmit
    public Result<Void> updateProfile(@Valid @RequestBody com.forge.modules.system.dto.user.UserProfileRequest request) {
        sysUserService.updateProfile(request);
        return Result.success();
    }

    @Operation(summary = "修改密码")
    @PutMapping("/password")
    @OperationLog(title = "个人中心", businessType = OperationLog.BusinessType.UPDATE, isSaveRequestData = false)
    @RepeatSubmit
    public Result<Void> updatePassword(@Valid @RequestBody com.forge.modules.system.dto.user.UserPasswordRequest request) {
        sysUserService.updatePassword(request);
        return Result.success();
    }

    @Operation(summary = "更新头像")
    @PutMapping("/avatar")
    @OperationLog(title = "个人中心", businessType = OperationLog.BusinessType.UPDATE)
    @RepeatSubmit
    public Result<Void> updateAvatar(@Valid @RequestBody com.forge.modules.system.dto.user.UserAvatarRequest request) {
        sysUserService.updateAvatar(request);
        return Result.success();
    }
}
