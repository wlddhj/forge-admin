package com.forge.modules.ai.controller.admin;

import com.forge.common.exception.BusinessException;
import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpService;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
import com.forge.modules.ai.dto.agent.McpDtos.Profile;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;

/** 租户只读 MCP 工具，查询权限独立于接入管理权限。 */
@RestController
@RequestMapping("/ai/mcp")
@Tag(name = "MCP 工具")
@RequiredArgsConstructor
public class AiMcpController {
    private final McpService service;
    private final BusinessAiEntryPolicy businessAi;

    /** 查看登记状态、配额和最近审计。 */
    @GetMapping("/setting")
    @Operation(summary = "查询本租户 MCP 工具设置")
    @PreAuthorize("hasAuthority('ai:mcp:query')")
    public Result<Profile> setting() {
        return Result.success(service.profile());
    }

    /** 按当前版本启用、更换或停止本租户接入。 */
    @PutMapping("/setting")
    @Operation(summary = "修改本租户 MCP 工具设置")
    @PreAuthorize("hasAuthority('ai:mcp:query') and hasAuthority('ai:mcp:manage')")
    @OperationLog(title = "设置 MCP 回执服务", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> change(@Valid @RequestBody Change input) {
        service.change(input);
        return Result.success();
    }

    /** 严格解码两个十进制字符串编号，拒绝重复字段、额外参数和隐式类型转换。 */
    @PostMapping(value = "/workflow-receipt", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询已成功投递的流程回调处理回执")
    @PreAuthorize("hasAuthority('ai:mcp:use') and hasAuthority('workflow:instance:query') and hasAuthority('workflow:callback:query')")
    public Result<Receipt> receipt(@RequestBody String body) {
        businessAi.requireEnabled();
        long instance;
        long record;
        try {
            var input = AgentJson.readCommand(body, Query.class);
            if (input == null) throw new NumberFormatException();
            instance = positive(input.instanceId());
            record = positive(input.recordId());
        } catch (JacksonException | NumberFormatException invalid) {
            throw new BusinessException(400, "只允许提供有效的流程实例和投递记录编号");
        }
        return Result.success(service.receipt(instance, record));
    }

    private static long positive(String id) {
        if (id == null || !id.matches("[1-9][0-9]{0,18}")) throw new NumberFormatException();
        return Long.parseLong(id);
    }

    /** 前端仅传实例和投递编号，实际订阅由服务端指定。 */
    private record Query(String instanceId, String recordId) {}
}
