package com.forge.modules.system.controller.admin;

import com.forge.common.exception.BusinessException;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.framework.web.annotation.RepeatSubmit;
import com.forge.modules.system.dto.dept.DeptImportResult;
import com.forge.modules.system.dto.dept.DeptLeaderOption;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.dto.dept.DeptResponse;
import com.forge.modules.system.dto.dept.DeptTreeResponse;
import com.forge.modules.system.service.SysDeptService;
import com.forge.modules.system.service.dept.DeptImportBatch;
import com.forge.modules.system.service.dept.DeptImportExcel;
import com.forge.modules.system.service.dept.DeptImportWriteException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 部门控制器
 *
 * @author standadmin
 */
@Tag(name = "部门管理")
@RestController
@RequestMapping("/system/dept")
@RequiredArgsConstructor
@Slf4j
public class SysDeptController {

    private final SysDeptService sysDeptService;
    private final DeptImportExcel deptImportExcel;

    @Operation(summary = "查询部门列表")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('system:dept:list')")
    public Result<List<DeptResponse>> list(
            @RequestParam(required = false) String deptName,
            @RequestParam(required = false) Integer status) {
        return Result.success(sysDeptService.listDepts(deptName, status));
    }

    @Operation(summary = "获取部门树")
    @GetMapping("/tree")
    public Result<List<DeptTreeResponse>> tree() {
        return Result.success(sysDeptService.getDeptTree());
    }

    @Operation(summary = "获取部门详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('system:dept:query')")
    public Result<DeptResponse> getInfo(@PathVariable Long id) {
        return Result.success(sysDeptService.getDeptDetail(id));
    }

    /** 查询当前租户启用的负责人账号选项，供新增或编辑部门时单选。 */
    @Operation(summary = "查询部门负责人选项")
    @GetMapping("/leader-options")
    @PreAuthorize("hasAnyAuthority('system:dept:add', 'system:dept:edit')")
    public Result<List<DeptLeaderOption>> listLeaderOptions() {
        return Result.success(sysDeptService.listLeaderOptions());
    }

    /**
     * 下载包含正式填写页和示例页的 Excel 模板，要求当前租户的完整部门数据范围。
     *
     * @param response 写入 .xlsx 文件流
     */
    @Operation(summary = "下载部门导入模板")
    @GetMapping("/import-template")
    @PreAuthorize("hasAuthority('system:dept:import')")
    public void downloadImportTemplate(HttpServletResponse response) {
        sysDeptService.requireDeptImportTenant();
        deptImportExcel.downloadTemplate(response);
    }

    /**
     * 上传部门工作簿并校验当前租户内的新增路径。
     *
     * @param file 第一个工作表为模板数据的 .xlsx 文件
     * @return 可通过的行数、原 Excel 行号和错误，无数据库写入
     */
    @Operation(summary = "校验部门导入文件")
    @PostMapping(value = "/import/validate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('system:dept:import')")
    public Result<DeptImportResult> validateImport(@RequestParam("file") MultipartFile file) {
        sysDeptService.requireDeptImportTenant();
        return Result.success(sysDeptService.validateDeptImport(deptImportExcel.read(file)));
    }

    /**
     * 重验部门工作簿，整批通过后按上级优先顺序写入。
     *
     * @param file 已校验的 .xlsx 文件
     * @param expectedTenantId 校验结果中的租户 ID
     * @return 实际创建数或精确到行的校验错误
     */
    @Operation(summary = "导入部门")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('system:dept:import')")
    @OperationLog(title = "部门管理", businessType = OperationLog.BusinessType.IMPORT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<DeptImportResult> importExcel(@RequestParam("file") MultipartFile file,
                                              @RequestParam("expectedTenantId") Long expectedTenantId) {
        Long tenantId = sysDeptService.requireDeptImportTenant();
        if (!tenantId.equals(expectedTenantId)) {
            throw new BusinessException("当前租户已切换，请重新校验文件");
        }
        DeptImportBatch batch = deptImportExcel.read(file);
        try {
            return Result.success(sysDeptService.importDepts(batch, expectedTenantId));
        } catch (DeptImportWriteException e) {
            return Result.success(e.getResult());
        } catch (DataAccessException | TransactionException e) {
            log.warn("部门导入写事务失败，租户 ID：{}", tenantId, e);
            throw new BusinessException("部门导入失败，请重新校验文件后重试");
        }
    }

    @Operation(summary = "新增部门")
    @PostMapping
    @PreAuthorize("hasAuthority('system:dept:add')")
    @OperationLog(title = "部门管理", businessType = OperationLog.BusinessType.INSERT)
    @RepeatSubmit
    public Result<Void> add(@Valid @RequestBody DeptRequest request) {
        sysDeptService.addDept(request);
        return Result.success();
    }

    @Operation(summary = "更新部门")
    @PutMapping
    @PreAuthorize("hasAuthority('system:dept:edit')")
    @OperationLog(title = "部门管理", businessType = OperationLog.BusinessType.UPDATE)
    @RepeatSubmit
    public Result<Void> edit(@Valid @RequestBody DeptRequest request) {
        sysDeptService.updateDept(request);
        return Result.success();
    }

    @Operation(summary = "删除部门")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('system:dept:delete')")
    @OperationLog(title = "部门管理", businessType = OperationLog.BusinessType.DELETE)
    @RepeatSubmit
    public Result<Void> delete(@PathVariable Long id) {
        sysDeptService.deleteDept(id);
        return Result.success();
    }
}
