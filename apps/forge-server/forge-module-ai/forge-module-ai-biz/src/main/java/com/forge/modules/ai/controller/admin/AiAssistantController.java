package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.agent.assistant.AssistantService;
import com.forge.modules.ai.dto.agent.AssistantDtos.Change;
import com.forge.modules.ai.dto.agent.AssistantDtos.Profile;
import com.forge.modules.ai.dto.agent.AssistantDtos.Reset;
import com.forge.modules.ai.dto.agent.AssistantDtos.Turn;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 仅操作登录人当前租户的设置。助手权限不能代替来源权限。 */
@RestController
@RequestMapping("/ai/assistant")
@Tag(name = "个人智能助手")
@Validated
@RequiredArgsConstructor
public class AiAssistantController {
    private static final String ACCESS = "hasAuthority('ai:assistant:query')";
    private final AssistantService service;

    /** 读取当前可用的对话目标和个人设置，不创建会话。 */
    @GetMapping("/setting")
    @Operation(summary = "查看个人助手设置")
    @PreAuthorize(ACCESS)
    public Result<Profile> setting() {
        return Result.success(service.profile());
    }

    /** 保存或取消默认目标，不授予模型或应用权限。 */
    @PutMapping("/setting")
    @Operation(summary = "设置默认对话目标")
    @PreAuthorize(ACCESS)
    @OperationLog(title = "设置默认对话目标", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> change(@Valid @RequestBody Change input) {
        service.change(input);
        return Result.success();
    }

    /** 按已读版本重置本人配置，不删除历史和个人资料。 */
    @PostMapping("/reset")
    @Operation(summary = "重置个人助手设置")
    @PreAuthorize(ACCESS)
    @OperationLog(title = "重置个人助手设置", businessType = OperationLog.BusinessType.UPDATE,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Void> reset(@Valid @RequestBody Reset input) {
        service.reset(input);
        return Result.success();
    }

    /** 运行和回复编号二选一，服务端独立复核对话、个人方法及记忆权限。 */
    @GetMapping("/turn")
    @Operation(summary = "查看本轮个性化参考")
    @PreAuthorize(ACCESS)
    public Result<Turn> turn(@RequestParam(required = false) @Positive Long runId,
                             @RequestParam(required = false) @Positive Long replyId) {
        return Result.success(service.turn(runId, replyId));
    }
}
