package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.ai.dto.response.AgentToolsResponse;
import com.forge.modules.ai.service.AgentToolCatalogService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 管理端只读工具目录及 Agent 工具详情。 */
@RestController
@RequestMapping("/ai/agent")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ai:agent:query')")
public class AiAgentToolController {

    private final AgentToolCatalogService catalog;

    /** 列出已部署工具的定义、可用状态及关联 Agent。 */
    @GetMapping("/tools")
    public Result<List<AgentToolsResponse.ToolItem>> list() {
        return Result.success(catalog.list());
    }

    /** 查询指定 Agent 的工具范围和来源。 */
    @GetMapping("/config/{id}/tools")
    public Result<AgentToolsResponse> get(@PathVariable Long id) {
        return Result.success(catalog.get(id));
    }
}
