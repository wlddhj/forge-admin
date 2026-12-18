package com.forge.modules.ai.controller.admin;

import com.forge.common.response.PageResult;
import com.forge.common.response.Result;
import com.forge.modules.ai.agent.mcp.McpCallHistory;
import com.forge.modules.ai.dto.agent.McpCallDtos.Detail;
import com.forge.modules.ai.dto.agent.McpCallDtos.Query;
import com.forge.modules.ai.dto.agent.McpDtos.Call;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** MCP 本地审计查询，不发起外部请求，也不消耗租户调用额度。 */
@RestController
@RequestMapping("/ai/mcp/calls")
@Tag(name = "MCP 调用诊断")
@RequiredArgsConstructor
public class AiMcpCallController {
    private final McpCallHistory history;

    /** 按时间和工具等条件分页，每页最多 1000 条。传运行编号时还需该运行的读取权限。 */
    @GetMapping
    @Operation(summary = "查询当前租户的 MCP 调用历史")
    @PreAuthorize("hasAuthority('ai:mcp:query')")
    public Result<PageResult<Call>> page(@Valid Query query) {
        return Result.success(history.page(query));
    }

    /** 仅返回本租户本次调用的诊断信息，不可见的关联运行不返回编号。 */
    @GetMapping("/{id}")
    @Operation(summary = "查看 MCP 调用阶段和诊断建议")
    @PreAuthorize("hasAuthority('ai:mcp:query')")
    public Result<Detail> detail(@PathVariable long id) {
        return Result.success(history.detail(id));
    }
}
