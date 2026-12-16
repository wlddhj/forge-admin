package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.service.AiSkillGrantService;
import com.forge.modules.ai.service.AiTenantSkillBindingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 平台分发和租户选用是独立权限。绑定角色额外检查原页面权限和资源归属。 */
@Tag(name = "技能授权与租户绑定")
@RestController
@RequestMapping("/ai")
@RequiredArgsConstructor
public class AiSkillAccessController {
    private static final String DISTRIBUTE = "hasAuthority('ai:skill:query') and hasAuthority('ai:skill:grant')";
    private static final String BIND = "hasAuthority('ai:tenant-skill:query') and hasAuthority('ai:tenant-skill:bind')"
            + " and ((#teamId == 0 and hasAuthority('ai:agent:query')) or (#teamId > 0 and hasAuthority('ai:team:edit')))";

    private final AiSkillGrantService grants;
    private final AiTenantSkillBindingService bindings;

    /** 仅平台分发人可查看指定版本的授权清单。 */
    @Operation(summary = "查询平台版本授权")
    @GetMapping("/skill/{id}/versions/{ref}/grants")
    @PreAuthorize(DISTRIBUTE)
    public Result<List<SkillDtos.Grantee>> list(@PathVariable long id, @PathVariable String ref) {
        return Result.success(grants.list(id, ref));
    }

    /** 给指定租户授予或撤销单个版本，不改变 Agent 当前绑定。 */
    @Operation(summary = "调整平台版本的租户授权")
    @PutMapping("/skill/{id}/versions/{ref}/grants")
    @PreAuthorize(DISTRIBUTE)
    @OperationLog(title = "调整平台技能授权", businessType = OperationLog.BusinessType.UPDATE, isSaveResponseData = false)
    public Result<Void> change(@PathVariable long id, @PathVariable String ref,
                               @Valid @RequestBody SkillDtos.Distribution request) {
        grants.change(id, ref, request);
        return Result.success();
    }

    /** 团队编号为零表示独立 Agent，团队内 Agent 编号为零表示主管。 */
    @Operation(summary = "查询租户技能绑定与可选版本")
    @GetMapping("/tenant-skill/bindings/{teamId}/{agentId}")
    @PreAuthorize(BIND)
    public Result<SkillDtos.Directory> get(@PathVariable long teamId, @PathVariable long agentId) {
        return Result.success(bindings.get(teamId, agentId));
    }

    /** 校验旧引用、授权与目标角色，替换当前租户的有序绑定。 */
    @Operation(summary = "更新租户技能绑定")
    @PutMapping("/tenant-skill/bindings/{teamId}/{agentId}")
    @PreAuthorize(BIND)
    @OperationLog(title = "更新租户技能绑定", businessType = OperationLog.BusinessType.UPDATE, isSaveResponseData = false)
    public Result<Void> update(@PathVariable long teamId, @PathVariable long agentId,
                               @Valid @RequestBody SkillDtos.Selection request) {
        bindings.update(teamId, agentId, request);
        return Result.success();
    }
}
