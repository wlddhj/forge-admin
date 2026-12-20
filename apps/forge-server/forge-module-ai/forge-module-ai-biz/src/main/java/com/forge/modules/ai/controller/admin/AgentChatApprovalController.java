package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Decision;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Review;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.State;
import com.forge.modules.ai.service.AgentChatApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 对话内只办理当前发起人原有权限范围内的通用工具待办。 */
@Tag(name = "AI Agent 对话审批")
@RestController
@RequestMapping("/ai/agent/run/{runId}/approval")
@RequiredArgsConstructor
public class AgentChatApprovalController {
    private final AgentChatApprovalService approvals;

    /** 读取当前待办。仅能查询运行时只返回状态，详细范围由服务端按办理资格生成。 */
    @Operation(summary = "查看本轮对话的工具审批请求")
    @GetMapping
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<Review> review(@PathVariable Long runId) {
        return Result.success(approvals.review(runId));
    }

    /** 只接受办理结论、意见与原请求版本。返回待办办理结果，后续执行仍跟踪原运行。 */
    @Operation(summary = "办理对话工具审批")
    @PostMapping
    @PreAuthorize("hasAuthority('ai:agent:query') and (hasAuthority('ai:agent:approve') or hasAuthority('ai:agent:reject'))")
    @OperationLog(title = "AI Agent 对话工具审批", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<State> decide(@PathVariable Long runId, @Valid @RequestBody Decision decision) {
        return Result.success(approvals.decide(runId, decision));
    }
}
