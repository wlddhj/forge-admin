package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.mcp.BotIdentityService;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Directory;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Disable;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Save;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Trial;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Outcome;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** BOT 服务身份为本租户共享配置，管理者同时需要 BOT 身份管理和 MCP 授权权限。 */
@Validated
@Tag(name = "BOT 服务身份")
@RestController
@RequestMapping("/ai/bot/identities")
@RequiredArgsConstructor
public class AiBotIdentityController {
    private static final String MANAGE = "hasAuthority('ai:bot:query') and hasAuthority('ai:bot:identity')"
            + " and hasAuthority('ai:mcp:query') and hasAuthority('ai:mcp:manage')";
    private final BotIdentityService identities;
    private final BotMcpGateway gateway;

    /** 分页查看当前租户的身份、今日用量和可选的公开仓库工具，不触发远端访问。 */
    @Operation(summary = "查看 BOT 服务身份")
    @GetMapping
    @PreAuthorize(MANAGE)
    public Result<Directory> list(@RequestParam(defaultValue = "1") @Min(1) int pageNum,
                                  @RequestParam(defaultValue = "20") @Min(1) @Max(1000) int pageSize) {
        return Result.success(identities.list(pageNum, pageSize));
    }

    /** 新授权仅对当前租户生效，不修改现有岗位。 */
    @Operation(summary = "新增 BOT 服务身份")
    @PostMapping
    @PreAuthorize(MANAGE)
    @OperationLog(title = "新增 BOT 服务身份", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> create(@Valid @RequestBody Save input) {
        identities.save(null, input);
        return Result.success();
    }

    /** 按最新版本替换授权与预算。 */
    @Operation(summary = "修改 BOT 服务身份")
    @PutMapping("/{id}")
    @PreAuthorize(MANAGE)
    @OperationLog(title = "修改 BOT 服务身份", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> edit(@PathVariable @Positive long id, @Valid @RequestBody Save input) {
        identities.save(id, input);
        return Result.success();
    }

    /** 即使工具已失效仍可按原身份版本停用，不发起外部请求。 */
    @Operation(summary = "停用 BOT 服务身份")
    @PutMapping("/{id}/disable")
    @PreAuthorize(MANAGE)
    @OperationLog(title = "停用 BOT 服务身份", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> disable(@PathVariable @Positive long id, @Valid @RequestBody Disable input) {
        identities.disable(id, input.revision());
        return Result.success();
    }

    /** 发起一次计入身份日预算的真实只读验证，只反馈本地结果，不返回仓库数据。 */
    @Operation(summary = "验证 BOT 服务身份调用")
    @PostMapping("/{id}/trial")
    @PreAuthorize(MANAGE + " and hasAuthority('ai:bot:run') and hasAuthority('ai:mcp:debug')")
    @OperationLog(title = "验证 BOT 服务身份调用", businessType = OperationLog.BusinessType.OTHER,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Outcome> trial(@PathVariable @Positive long id, @Valid @RequestBody Trial input) {
        return Result.success(gateway.trial(id, input));
    }
}
