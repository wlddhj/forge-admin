package com.forge.modules.ai.agent.application;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.TeamToolPolicy;
import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.dto.agent.ApplicationDtos.Entry;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 按调用人的有效权限构建只读目录。这里只读配置投影，禁止调用 prepare、执行工具或创建任务。 */
@Component
@RequiredArgsConstructor
public class ApplicationCatalog {
    private final TenantProperties tenants;
    private final AiAgentConfigMapper configs;
    private final AiAgentTeamMapper teams;
    private final AiAgentTeamMemberMapper members;
    private final AgentCatalog agents;
    private final BotAccess bots;
    private final AgentAccessPolicy policy;

    /** 身份与可见入口一起传递，不允许外部指定租户或用户。 */
    record Scope(long tenant, long user, List<Entry> entries) {}

    /** 每次读取或修改偏好均重建权限交集，收藏本身不能赋予访问资格。 */
    Scope current() {
        long tenant = TenantSkillScope.checkUser(tenants);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw new BusinessException(403, "请先登录");
        var permissions = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        if (!permissions.contains("ai:application:query")) throw new BusinessException(403, "无权访问应用中心");

        var enabled = enabled();
        var entries = new ArrayList<>(interactive(tenant, permissions, enabled));
        // 岗位列表始终由 BotService 限定本人。查询历史与新建模板分权，停用模板不影响历史追溯。
        if (permissions.contains("ai:bot:query")) {
            entries.add(new Entry("bot:mine", "BOT", "我的巡检岗位", "查看本人的巡检计划、执行记录与汇报，管理周期和静默时段。"));
        }
        for (var config : enabled) {
            if (!AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())) continue;
            var definition = agents.find(config.getAgentCode());
            if (definition == null) continue;
            var app = definition.application();
            if (app == null || !permissions.containsAll(app.permissions())) continue;
            if (definition instanceof GitHubProjectAgent) {
                // 项目巡检在新建岗位时选择服务身份，不复用个人业务工具或对话白名单。
                entries.add(new Entry("template:" + config.getAgentCode(), "BOT", app.name(), app.description()));
            } else if (definition instanceof BotTemplate<?>) {
                var template = bots.template(config.getAgentCode());
                if (!template.sourceTool().allowed()) continue;
                var allowed = policy.codes(policy.find(tenant, config.getId(), 0));
                if (allowed != null && !allowed.containsAll(template.spec().toolCodes())) continue;
                entries.add(new Entry("template:" + config.getAgentCode(), "BOT", app.name(), app.description()));
            } else {
                entries.add(new Entry("business:" + config.getAgentCode(), "BUSINESS", app.name(), app.description()));
            }
        }
        return new Scope(tenant, UserContext.getCurrentUserId(), List.copyOf(entries));
    }

    /** 个人助手只复用对话目标的资格校验，不借此访问业务应用、收藏或岗位。 */
    public List<Entry> chatTargets() {
        long tenant = TenantSkillScope.checkUser(tenants);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) throw new BusinessException(403, "请先登录");
        var permissions = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        if (!permissions.contains("ai:assistant:query")) throw new BusinessException(403, "无权访问个人助手");
        return interactive(tenant, permissions, enabled());
    }

    private List<AiAgentConfig> enabled() {
        return configs.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                .select(AiAgentConfig::getId, AiAgentConfig::getAgentCode, AiAgentConfig::getAgentName,
                        AiAgentConfig::getDescription, AiAgentConfig::getExecutionMode, AiAgentConfig::getGraphKey)
                .eq(AiAgentConfig::getStatus, 1).orderByAsc(AiAgentConfig::getId));
    }

    private List<Entry> interactive(long tenant, Set<String> permissions, List<AiAgentConfig> enabled) {
        var entries = new ArrayList<Entry>();
        if (permissions.containsAll(Set.of("ai:chat:list", "ai:chat:query", "ai:chat:create", "ai:agent:run"))) {
            var interactive = enabled.stream().filter(a -> AiAgentConfig.MODE_LEGACY.equals(a.getExecutionMode())
                    && ConversationalAssistantGraph.GRAPH_KEY.equals(a.getGraphKey())).toList();
            if (permissions.contains("ai:agent:query")) {
                for (var agent : interactive) {
                    entries.add(new Entry("agent:" + agent.getId(), "AGENT", agent.getAgentName(),
                            agent.getDescription()));
                }
            }
            if (permissions.contains("ai:team:query")) {
                addTeams(entries, tenant, interactive.stream().map(AiAgentConfig::getId).collect(Collectors.toSet()));
            }
        }
        return entries;
    }

    /** 批量验证成员。团队和单 Agent 可同名、同号，标识必须保留来源类型。 */
    private void addTeams(List<Entry> entries, long tenant, Set<Long> interactive) {
        if (interactive.isEmpty()) return;
        var available = teams.selectList(new LambdaQueryWrapper<AiAgentTeam>()
                .select(AiAgentTeam::getId, AiAgentTeam::getTeamName, AiAgentTeam::getDescription)
                .eq(AiAgentTeam::getTenantId, tenant).eq(AiAgentTeam::getStatus, 1).orderByAsc(AiAgentTeam::getId));
        if (available.isEmpty()) return;
        var byTeam = members.selectList(new LambdaQueryWrapper<AiAgentTeamMember>()
                .select(AiAgentTeamMember::getTeamId, AiAgentTeamMember::getAgentId, AiAgentTeamMember::getAllowedTools)
                .eq(AiAgentTeamMember::getTenantId, tenant)
                .in(AiAgentTeamMember::getTeamId, available.stream().map(AiAgentTeam::getId).toList()))
                .stream().collect(Collectors.groupingBy(AiAgentTeamMember::getTeamId));
        for (var team : available) {
            var group = byTeam.get(team.getId());
            if (group == null || group.stream().anyMatch(m -> !interactive.contains(m.getAgentId()))) continue;
            try {
                // 运行时会拒绝损坏的团队工具策略，单个团队异常不应使整个目录不可用。
                for (var member : group) TeamToolPolicy.read(member.getAllowedTools());
            } catch (BusinessException invalid) {
                continue;
            }
            entries.add(new Entry("team:" + team.getId(), "AGENT", team.getTeamName(), team.getDescription()));
        }
    }
}
