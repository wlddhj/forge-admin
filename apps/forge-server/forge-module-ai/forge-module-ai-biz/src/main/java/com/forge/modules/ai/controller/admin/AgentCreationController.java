package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.View;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Created;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Draft;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Publish;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Template;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.Tested;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.TrialFailure;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.TrialRequest;
import com.forge.modules.ai.service.AgentCapabilityTrialService.CreationTrialException;
import com.forge.modules.ai.service.AgentCreationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 创建独立对话 Agent 的专用入口。全局配置权限与试跑权限分别检查。 */
@Tag(name = "Agent 创建向导")
@RestController
@RequestMapping("/ai/agent/creation")
@RequiredArgsConstructor
public class AgentCreationController {
    private static final String EDIT = "hasAuthority('ai:agent:query') and hasAuthority('ai:agent:config')";
    private static final String TRIAL = EDIT + " and hasAuthority('ai:agent:trial') and hasAuthority('ai:agent:run')";
    private final AgentCreationService creation;

    /** 返回内置模板、技能和启用后需另行授权的工具说明。 */
    @Operation(summary = "获取 Agent 应用模板")
    @GetMapping("/templates")
    @PreAuthorize(EDIT)
    public Result<List<Template>> templates() {
        return Result.success(creation.templates());
    }

    /** 仅解析拟启用的配置，返回当前操作者的预览指纹。 */
    @Operation(summary = "预览新 Agent 配置")
    @PostMapping("/preview")
    @PreAuthorize(EDIT)
    public Result<View> preview(@Valid @RequestBody Draft draft) {
        return Result.success(creation.preview(draft));
    }

    /** 按预览指纹调用一次文本模型，计入当前租户试跑用量。 */
    @Operation(summary = "试跑新 Agent")
    @PostMapping("/trial")
    @PreAuthorize(TRIAL)
    public Result<Tested> trial(@Valid @RequestBody TrialRequest request) {
        return Result.success(creation.trial(request));
    }

    /** 已发生的试跑失败仍返回非成功业务码和本轮用量，客户端不能从失败响应中获得启用凭证。 */
    @ExceptionHandler(CreationTrialException.class)
    public Result<TrialFailure> trialFailure(CreationTrialException failure) {
        var result = Result.<TrialFailure>failed(failure.getCode(), failure.getMessage());
        result.setData(failure.failure());
        return result;
    }

    /** 凭有效试跑结果创建并启用全局配置，操作日志排除指令、试跑凭证及响应。 */
    @Operation(summary = "创建并启用 Agent")
    @PostMapping("/publish")
    @PreAuthorize(TRIAL)
    @OperationLog(title = "从模板创建 Agent", businessType = OperationLog.BusinessType.INSERT,
            isSaveRequestData = false, isSaveResponseData = false)
    public Result<Created> publish(@Valid @RequestBody Publish request) {
        return Result.success(creation.publish(request));
    }
}
