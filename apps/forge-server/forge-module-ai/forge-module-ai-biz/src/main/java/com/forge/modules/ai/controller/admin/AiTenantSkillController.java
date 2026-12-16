package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.service.AiSkillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 当前租户的私有技能中心。权限分离，操作日志不复制方法正文、模型输出和审核意见。 */
@Tag(name = "租户私有技能中心")
@RestController
@RequestMapping("/ai/tenant-skill")
public class AiTenantSkillController {
    private final AiSkillService service;

    /** 独立服务保证租户请求不可通过传入平台编号切换数据表。 */
    public AiTenantSkillController(@Qualifier("tenantSkillService") AiSkillService service) {
        this.service = service;
    }

    /** 按关键字和工作稿状态分页返回目录，不含正文。 */
    @Operation(summary = "查询租户私有技能目录")
    @GetMapping("/list")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query')")
    public Result<SkillDtos.PageResult> page(@RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String state,
                                             @RequestParam(defaultValue = "1") int pageNum,
                                             @RequestParam(defaultValue = "20") int pageSize) {
        return Result.success(service.page(keyword, state, pageNum, pageSize));
    }

    /** 读取当前工作稿、试跑信息、各版本内容和审核历史。 */
    @Operation(summary = "查看租户私有技能详情")
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query')")
    public Result<SkillDtos.Detail> detail(@PathVariable long id) {
        return Result.success(service.detail(id));
    }

    /** 查看精确版本对应的 Agent 与最小在途运行清单。 */
    @Operation(summary = "查看版本影响范围")
    @GetMapping("/{id}/versions/{ref}/impact")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query')")
    public Result<SkillDtos.Impact> impact(@PathVariable long id, @PathVariable String ref) {
        return Result.success(service.impact(id, ref));
    }

    /** 生成租户私有技能建议。模型调用同时要求编辑和试跑权限，确认保存仍需走新建接口。 */
    @Operation(summary = "AI 生成租户私有技能草稿")
    @PostMapping("/generate")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:edit') "
            + "and hasAuthority('ai:tenant-skill:trial')")
    @OperationLog(title = "AI 生成租户私有技能草稿", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<AgentOutcome.View<SkillDtos.Content>> generate(@Valid @RequestBody SkillDtos.Generate request) {
        return Result.success(service.generate(request));
    }

    /** 创建租户私有技能草稿。 */
    @Operation(summary = "创建租户私有技能草稿")
    @PostMapping
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:edit')")
    @OperationLog(title = "创建租户私有技能草稿", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Long> create(@Valid @RequestBody SkillDtos.Draft request) {
        return Result.success(service.create(request));
    }

    /** 保存当前修订的草稿并清除旧审核和试跑。 */
    @Operation(summary = "保存当前修订的草稿并清除旧审核和试跑")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:edit')")
    @OperationLog(title = "保存当前修订的草稿并清除旧审核和试跑", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> edit(@PathVariable long id, @Valid @RequestBody SkillDtos.Draft request) {
        service.edit(id, request);
        return Result.success();
    }

    /** 按固定虚构输入试跑并对比当前可用版本。 */
    @Operation(summary = "按固定虚构输入试跑并对比当前可用版本")
    @PostMapping("/{id}/trial")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:trial')")
    @OperationLog(title = "按固定虚构输入试跑并对比当前可用版本", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<SkillDtos.Trial> trial(@PathVariable long id, @Valid @RequestBody SkillDtos.Revision request) {
        return Result.success(service.trial(id, request.revision()));
    }

    /** 锁定试跑通过的修订并送审。 */
    @Operation(summary = "锁定试跑通过的修订并送审")
    @PostMapping("/{id}/submit")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:edit')")
    @OperationLog(title = "锁定试跑通过的修订并送审", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> submit(@PathVariable long id, @Valid @RequestBody SkillDtos.Revision request) {
        service.submit(id, request.revision());
        return Result.success();
    }

    /** 审核内容指纹并记录人工评测意见。 */
    @Operation(summary = "审核内容指纹并记录人工评测意见")
    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:review')")
    @OperationLog(title = "审核内容指纹并记录人工评测意见", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> review(@PathVariable long id, @Valid @RequestBody SkillDtos.Review request) {
        service.review(id, request);
        return Result.success();
    }

    /** 发布审核通过的版本，保留已有绑定。 */
    @Operation(summary = "发布审核通过的版本，保留已有绑定")
    @PostMapping("/{id}/publish")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:publish')")
    @OperationLog(title = "发布审核通过的版本，保留已有绑定", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<String> publish(@PathVariable long id, @Valid @RequestBody SkillDtos.Revision request) {
        return Result.success(service.publish(id, request.revision()));
    }

    /** 停用指定版本，保留原审批的恢复能力。 */
    @Operation(summary = "停用指定版本，保留原审批的恢复能力")
    @PostMapping("/{id}/versions/{ref}/disable")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:publish')")
    @OperationLog(title = "停用指定版本，保留原审批的恢复能力", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> disable(@PathVariable long id, @PathVariable String ref, @Valid @RequestBody SkillDtos.Retirement request) {
        service.retire(id, ref, request, false);
        return Result.success();
    }

    /** 紧急撤回并终止受影响的在途运行。 */
    @Operation(summary = "紧急撤回并终止受影响的在途运行")
    @PostMapping("/{id}/versions/{ref}/withdraw")
    @PreAuthorize("hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:withdraw')")
    @OperationLog(title = "紧急撤回并终止受影响的在途运行", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> withdraw(@PathVariable long id, @PathVariable String ref, @Valid @RequestBody SkillDtos.Retirement request) {
        service.retire(id, ref, request, true);
        return Result.success();
    }
}
