package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Document;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Excerpt;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Knowledge;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.KnowledgeUpdate;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Policy;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.ToolUpdate;
import com.forge.modules.ai.service.AgentAccessService;
import com.forge.modules.ai.service.AgentCitationService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 独立维护当前租户的工具白名单和当前用户的知识库，禁止指定其他租户或用户。 */
@Tag(name = "Agent 知识与工具")
@RestController
@RequestMapping("/ai/agent/config/{id}/access")
@RequiredArgsConstructor
public class AgentAccessController {
    private static final String TOOLS = "hasAuthority('ai:agent:query') and hasAuthority('ai:agent:tools')";
    private static final String KNOWLEDGE = "hasAuthority('ai:agent:query') and hasAuthority('ai:agent:knowledge') "
            + "and hasAuthority('ai:document:query')";
    private final AgentAccessService service;
    private final AgentCitationService citations;

    /** 根据工具步骤和从零开始的引用序号定位。禁止指定原文、文档或任意偏移量。 */
    @Operation(summary = "核验运行步骤中的知识引用")
    @GetMapping("/citations/{stepId}/{index}")
    @PreAuthorize(KNOWLEDGE + " and hasAuthority('ai:agent:run')")
    public Result<Excerpt> citation(@PathVariable long id, @PathVariable long stepId, @PathVariable int index) {
        return Result.success(citations.get(id, stepId, index));
    }

    /** 查询租户白名单、审批策略和每个工具的可选范围，不返回个人绑定。 */
    @Operation(summary = "读取租户工具白名单")
    @GetMapping("/tools")
    @PreAuthorize(TOOLS)
    public Result<Policy> tools(@PathVariable long id) {
        return Result.success(service.tools(id));
    }

    /** 按旧版本一起替换租户白名单和审批策略，不允许降低平台强制审批下限。 */
    @Operation(summary = "更新租户工具白名单")
    @PutMapping("/tools")
    @PreAuthorize(TOOLS)
    @OperationLog(title = "更新租户工具白名单", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> updateTools(@PathVariable long id, @Valid @RequestBody ToolUpdate request) {
        service.updateTools(id, request);
        return Result.success();
    }

    /** 仅查询本人的知识绑定。 */
    @Operation(summary = "读取个人知识库")
    @GetMapping("/knowledge")
    @PreAuthorize(KNOWLEDGE)
    public Result<Knowledge> knowledge(@PathVariable long id) {
        return Result.success(service.knowledge(id));
    }

    /** 仅返回本人已解析文档的名称与编号。 */
    @Operation(summary = "搜索可绑定文档")
    @GetMapping("/documents")
    @PreAuthorize(KNOWLEDGE)
    public Result<List<Document>> search(@PathVariable long id, @RequestParam(defaultValue = "") String keyword) {
        return Result.success(service.search(id, keyword));
    }

    /** 以本人身份按旧版本替换知识库文档。 */
    @Operation(summary = "更新个人知识库")
    @PutMapping("/knowledge")
    @PreAuthorize(KNOWLEDGE)
    @OperationLog(title = "更新个人知识库", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> updateKnowledge(@PathVariable long id, @Valid @RequestBody KnowledgeUpdate request) {
        service.updateKnowledge(id, request);
        return Result.success();
    }
}
