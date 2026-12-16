package com.forge.modules.ai.controller.admin;

import com.forge.common.response.Result;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Draft;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Trial;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.TrialRequest;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.View;
import com.forge.modules.ai.service.AgentCapabilityService;
import com.forge.modules.ai.service.AgentCapabilityTrialService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 独立 Agent 的生效配置、草稿差异和只读试跑。只接收入口选择，不接受用户、租户或资源标识。 */
@Tag(name = "Agent 能力配置")
@RestController
@RequestMapping("/ai/agent/config/{id}/capabilities")
@RequiredArgsConstructor
public class AgentCapabilityController {
    private final AgentCapabilityService capabilities;
    private final AgentCapabilityTrialService trials;

    /** 根据当前登录人及租户显示能力。scheduled 只切换通用入口的工具与模型策略。 */
    @Operation(summary = "查看 Agent 生效能力")
    @GetMapping
    @PreAuthorize("hasAuthority('ai:agent:query')")
    public Result<View> get(@PathVariable long id, @RequestParam(defaultValue = "false") boolean scheduled) {
        return Result.success(capabilities.preview(id, null, scheduled));
    }

    /** 校验拟保存的全局配置，返回生效能力和差异，不写库。 */
    @Operation(summary = "预览 Agent 配置差异")
    @PostMapping("/preview")
    @PreAuthorize("hasAuthority('ai:agent:query') and hasAuthority('ai:agent:config')")
    public Result<View> preview(@PathVariable long id, @RequestParam(defaultValue = "false") boolean scheduled,
                                @Valid @RequestBody Draft draft) {
        return Result.success(capabilities.preview(id, draft, scheduled));
    }

    /** 单次模型试跑。请求含草稿时服务再次核对全局配置编辑权限，不持久化输入和输出。 */
    @Operation(summary = "只读试跑 Agent 决策模型")
    @PostMapping("/trial")
    @PreAuthorize("hasAuthority('ai:agent:query') and hasAuthority('ai:agent:run') and hasAuthority('ai:agent:trial')")
    public Result<Trial> trial(@PathVariable long id, @RequestParam(defaultValue = "false") boolean scheduled,
                               @Valid @RequestBody TrialRequest request) {
        return Result.success(trials.run(id, scheduled, request));
    }
}
