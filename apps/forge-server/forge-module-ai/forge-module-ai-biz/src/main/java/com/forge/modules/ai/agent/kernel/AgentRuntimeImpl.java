package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunEvent;
import com.forge.modules.ai.api.agent.AgentRunRequest;
import com.forge.modules.ai.api.agent.AgentRunResult;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Objects;
import java.util.function.Consumer;

/** 解析全局配置和本次工具授权，将业务运行交给通用编排图。 */
@Service
@RequiredArgsConstructor
public class AgentRuntimeImpl implements AgentRuntime {

    private final AiAgentConfigMapper configMapper;
    private final AgentGraphRunner runner;
    private final TenantProperties tenantProperties;
    private final ObjectMapper objectMapper;

    @Override
    public AgentRunResult run(AgentRunRequest request, Consumer<AgentRunEvent> observer) {
        ToolExecutionContext scope = request.scope();
        requireTrustedScope(scope);
        if (request.agentCode() == null || request.agentCode().isBlank()
                || request.input() == null || request.input().isBlank()) {
            throw new BusinessException("Agent 编码和输入不能为空");
        }
        AiAgentConfig config = configMapper.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getAgentCode, request.agentCode()));
        if (config == null || !AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())) {
            throw new BusinessException(403, "当前入口无法运行该 Agent");
        }
        if (!Integer.valueOf(1).equals(config.getStatus())) {
            throw new BusinessException(403, "Agent 已停用");
        }
        AgentBusinessSettings settings = AgentBusinessSettings.from(config, objectMapper);
        if (scope.source() == null || !settings.sources().contains(scope.source())) {
            throw new BusinessException(403, "当前入口无法运行该 Agent");
        }
        requireReadOnlyTools(request);
        var effectiveTools = request.tools().stream().filter(tool -> settings.tools().contains(tool.name())).toList();
        var effectiveRequest = new AgentRunRequest(request.agentCode(), request.input(), scope, effectiveTools);
        return runner.runBusiness(config, effectiveRequest, observer);
    }

    /** 校验来源绑定的调用人和租户，业务资源的授权由业务调用方先完成。 */
    private void requireTrustedScope(ToolExecutionContext scope) {
        if (scope == null || !scope.hasUser() || !Objects.equals(scope.userId(), UserContext.getCurrentUserId())
                || scope.resourceType() == null || scope.resourceType().isBlank()
                || scope.resourceId() == null || scope.resourceId().isBlank()) {
            throw new BusinessException(403, "缺少已授权的 Agent 业务范围");
        }
        if (Boolean.TRUE.equals(tenantProperties.getEnable())
                && (scope.tenantId() == null || TenantContextHolder.isIgnore()
                || !Objects.equals(scope.tenantId(), TenantContextHolder.getTenantId()))) {
            throw new BusinessException(403, "缺少有效的 Agent 租户范围");
        }
    }

    /** 业务入口只执行只读工具，拒绝重复编码以免工具实现相互覆盖。 */
    private void requireReadOnlyTools(AgentRunRequest request) {
        var names = new HashSet<String>();
        for (AgentTool tool : request.tools()) {
            if (tool.highRisk() || tool.name() == null || tool.name().isBlank() || !names.add(tool.name())) {
                throw new BusinessException(403, "工具超出业务 Agent 的授权范围");
            }
        }
    }

}
