package com.forge.modules.ai.service;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Excerpt;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;

/** 仅从持久化的工具步骤解析文档坐标。查看运行记录的权限不能替代原发起人的文档权限。 */
@Service
@RequiredArgsConstructor
public class AgentCitationService {
    private final AiAgentRunStepMapper steps;
    private final AiAgentRunMapper runs;
    private final AiAgentConfigMapper agents;
    private final ToolRegistry tools;
    private final TenantProperties tenants;
    private final ObjectMapper json;

    /** index 从 0 开始。资源不属于本人、授权消失、内容改变或旧记录没有引用均返回 404。 */
    public Excerpt get(long agentId, long stepId, int index) {
        long tenant = TenantSkillScope.checkUser(tenants);
        var user = UserContext.getCurrentUserId();
        var step = steps.selectById(stepId);
        if (step == null || !Objects.equals(step.getTenantId(), tenant) || index < 0 || index >= 10
                || !DocumentSearchTool.CODE.equals(step.getToolName()) || !"SUCCESS".equals(step.getStatus())
                || step.getStepOutput() == null) throw missing();
        var run = runs.selectById(step.getRunId());
        if (run == null || !Objects.equals(run.getTenantId(), tenant) || !user.equals(run.getUserId())
                || run.getTeamId() == null && !Objects.equals(run.getAgentId(), agentId)) throw missing();
        var config = agents.selectById(agentId);
        if (config == null || !Integer.valueOf(1).equals(config.getStatus())) throw missing();
        DocumentSearchTool.Citation ref;
        try {
            var payload = json.readTree(step.getStepOutput());
            if (payload.path("agentId").asLong(0) != agentId) throw missing();
            ref = json.treeToValue(payload.path("citations").path(index), DocumentSearchTool.Citation.class);
            if (ref == null) throw missing();
        } catch (RuntimeException invalid) {
            throw missing();
        }
        var caller = ToolExecutionContext.of(user, TenantContextHolder.getTenantId());
        var registry = tools.legacyRun(caller).forAgent(agentId, run.getTeamId(), caller);
        var receipt = AgentJson.write(new DocumentSearchTool.SearchResult(List.of(ref), false));
        var hit = registry.evidence(receipt).stream().findFirst().orElseThrow(this::missing);
        return new Excerpt(hit.citation(), hit.fileName(), hit.matchedField(), hit.snippet());
    }

    private BusinessException missing() {
        return new BusinessException(404, "引用已失效或无权查看，请重新检索");
    }
}
