package com.forge.modules.demo.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.framework.plugin.guard.PluginGuard;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.demo.dto.ProjectResponse;
import com.forge.modules.demo.dto.ProjectSubmitRequest;
import com.forge.modules.demo.plugin.DemoPluginDescriptor;
import com.forge.modules.demo.service.ProjectApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 项目立项管理（业务模块接入工作流示例）
 *
 * @author forge-admin
 */
@PluginGuard(DemoPluginDescriptor.PLUGIN_CODE)
@Tag(name = "项目立项管理")
@RestController
@RequestMapping("/demo/project")
@RequiredArgsConstructor
public class ProjectApprovalController {

    private final ProjectApprovalService projectService;

    /** 分页查询立项。pendingForMe 指定仅查询当前用户可办理的审批，默认展示业务权限范围内全部记录。 */
    @Operation(summary = "分页查询立项记录")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('demo:project:list')")
    public Result<PageResult<ProjectResponse>> list(@RequestParam(defaultValue = "1") int pageNum,
                                                    @RequestParam(defaultValue = "20") int pageSize,
                                                    @RequestParam(required = false) String projectName,
                                                    @RequestParam(required = false) String approveStatus,
                                                    @RequestParam(defaultValue = "false") boolean pendingForMe) {
        Page<ProjectResponse> page = projectService.pageProjects(pageNum, pageSize, projectName, approveStatus, pendingForMe);
        PageResult<ProjectResponse> result = PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
        return Result.success(result);
    }

    /** 立项业务页详情，需要独立的业务查询权限。 */
    @Operation(summary = "立项详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('demo:project:query')")
    public Result<ProjectResponse> getInfo(@PathVariable Long id) {
        return Result.success(projectService.getProject(id));
    }

    /** 只读预览入口，按当前租户的插件状态、流程查询权限和最新实例绑定授权。 */
    @Operation(summary = "预览流程实例绑定的立项详情")
    @GetMapping("/{id}/preview/{instanceId}")
    @PreAuthorize("hasAuthority('workflow:instance:query')")
    public Result<ProjectResponse> preview(@PathVariable Long id, @PathVariable Long instanceId) {
        return Result.success(projectService.getProjectPreview(id, instanceId));
    }

    /** 校验立项字段后保存单据并发起审批。 */
    @Operation(summary = "提交立项并发起审批流程")
    @PostMapping("/submit")
    @PreAuthorize("hasAuthority('demo:project:add')")
    @OperationLog(title = "项目立项管理", businessType = OperationLog.BusinessType.INSERT)
    public Result<Long> submit(@Valid @RequestBody ProjectSubmitRequest request) {
        return Result.success(projectService.submitProject(request));
    }

    /** 字段格式错误发生在 Bean 校验之前，按请求参数错误返回。 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Result<Void> invalidProjectInput() {
        return Result.failed(400, "立项数据格式有误，请检查立项日期、开标日期时间和参标单位数（非负整数）");
    }

    @Operation(summary = "发起人撤销（流程实例撤销，状态由事件回写）")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('demo:project:edit')")
    @OperationLog(title = "项目立项管理", businessType = OperationLog.BusinessType.DELETE)
    public Result<Void> cancel(@PathVariable Long id) {
        projectService.cancelProject(id);
        return Result.success();
    }
}
