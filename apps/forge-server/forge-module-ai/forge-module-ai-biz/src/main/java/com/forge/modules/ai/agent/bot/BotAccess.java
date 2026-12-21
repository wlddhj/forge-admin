package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.mcp.BotIdentityService;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Template;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.entity.AiBotReport;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.function.Supplier;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** 岗位只能由本人维护、执行和读取。后台扫描只能用库内身份，跨线程后重新加载权限。 */
@Component
@RequiredArgsConstructor
public class BotAccess {
    private final TenantProperties tenants;
    private final TenantApi tenantApi;
    private final AiBotMapper bots;
    private final AiAgentConfigMapper configs;
    private final AgentCatalog catalog;
    private final AgentAccessPolicy policy;
    private final AssistantToolAccess identities;
    private final BotIdentityService services;

    /** 负责人业务查询只接受单一只读工具。GitHub 项目巡检使用独立的服务身份入口。 */
    public BotTemplate<?> template(String code) {
        if (!(catalog.find(code) instanceof BotTemplate<?> template) || template instanceof ApprovedAgent<?, ?, ?>
                || template.spec().tools().size() != 1 || template.sourceTool().effect() != Effect.READ
                || template.sourceTool().highRisk()) {
            throw new BusinessException("当前岗位模板不可用");
        }
        return template;
    }

    /** 仅展示部署过的模板元数据，实际权限在每次操作时重新判断。 */
    public List<Template> templates() {
        tenant();
        var templates = new ArrayList<>(catalog.definitions().stream().filter(BotTemplate.class::isInstance)
                .map(bean -> template(bean.spec().code()).spec())
                .map(s -> new Template(s.code(), s.name(), s.prompt(), s.tools().getFirst().title(), s.timeoutSeconds()))
                .toList());
        // 保留原业务模板的默认顺序。没有管理资格的用户不会得到额外的模板入口。
        if (catalog.find(GitHubProjectAgent.CODE) instanceof GitHubProjectAgent agent && canBind()) {
            var spec = agent.spec();
            templates.add(new Template(spec.code(), spec.name(), spec.prompt(), "GitHub 公开仓库", spec.timeoutSeconds()));
        }
        return templates;
    }

    private boolean canBind() {
        return AssistantAccess.has("ai:bot:query", "ai:bot:identity", "ai:mcp:query", "ai:mcp:manage");
    }

    /** 绑定目标只允许来自本租户已启用且全部有效的版本。旧模板不能借新增字段扩展其执行能力。 */
    void configure(Settings input) {
        if (GitHubProjectAgent.CODE.equals(input.templateCode())) {
            if (!canBind()) throw new BusinessException(403, "无权为岗位绑定服务身份");
            project();
            services.checkAssignment(input.identityId(), input.identityRevision());
        } else {
            template(input.templateCode());
            if (input.identityId() != null || input.identityRevision() != null) {
                throw new BusinessException(400, "流程巡检不能绑定服务身份");
            }
        }
    }

    GitHubProjectAgent project() {
        if (catalog.find(GitHubProjectAgent.CODE) instanceof GitHubProjectAgent agent) return agent;
        throw new BusinessException(403, "当前部署未提供 GitHub 项目巡检");
    }

    static boolean project(AiBot bot) {
        return GitHubProjectAgent.CODE.equals(bot.getTemplateCode());
    }

    /** 登录入口强制选择业务租户，单租户部署统一为 1。 */
    public long tenant() { return TenantSkillScope.checkUser(tenants); }

    /** 任何用户请求都同时限定租户和负责人，避免通过编号探测其他岗位。 */
    public AiBot owned(long id, boolean lock) {
        return lookup(id, tenant(), UserContext.getCurrentUserId(), lock);
    }

    /** 仅供可信调度队列使用。行锁串行化同一实例的窗口、改配、尝试和预算。 */
    AiBot locked(long id, long tenant) { return lookup(id, tenant, null, true); }

    /** 仅供完成接收人或候选人鉴权后的汇报正文定位，不能从请求中提供负责人。 */
    AiBot reportSource(AiBotReport row) {
        if (!Objects.equals(row.getTenantId(), tenant())) throw new BusinessException(404, "汇报不存在");
        return lookup(row.getBotId(), row.getTenantId(), row.getOwnerId(), false);
    }

    private AiBot lookup(long id, long tenant, Long owner, boolean lock) {
        var bot = bots.selectOne(new LambdaQueryWrapper<AiBot>().eq(AiBot::getTenantId, tenant)
                .eq(AiBot::getId, id).eq(owner != null, AiBot::getOwnerId, owner).last(lock, "FOR UPDATE"));
        if (bot == null) throw new BusinessException(404, "岗位不存在");
        return bot;
    }

    /** 详情显示草稿和重试入口前复用原岗位的模板、业务工具和配置检查，执行时仍须再次鉴权。 */
    public boolean canUse(long botId, long executionId) {
        try {
            var bot = owned(botId, false);
            return asOperator(bot, false, () -> !project(bot) || bots.matchingAttempt(bot, executionId) == 1);
        } catch (BusinessException denied) {
            return false;
        }
    }

    /** 以最新身份运行，定时任务还必须保留启停权限。撤权后的历史草稿同样禁止读取。 */
    public <T> T asOwner(AiBot bot, boolean scheduled, Function<BotTemplate<?>, T> action) {
        return asOperator(bot, scheduled, () -> action.apply(template(bot.getTemplateCode())));
    }

    /** 复核当前负责人仍有管理、运行及业务权限。个人登录态只用于岗位控制和业务运行归属，不作为 MCP 访问凭证。 */
    <T> T asOperator(AiBot bot, boolean scheduled, Supplier<T> action) {
        long tenant = bot.getTenantId();
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        // 单租户 HTTP 请求可没有租户头，工作线程始终显式携带业务租户。
        Long context = TenantContextHolder.getTenantId();
        if (context != null && context != tenant) throw new BusinessException(403, "岗位租户不匹配");
        return identities.asCaller(ToolExecutionContext.of(bot.getOwnerId(), context), () -> {
            var permissions = SecurityContextHolder.getContext().getAuthentication().getAuthorities();
            if (!Objects.equals(bot.getOwnerId(), UserContext.getCurrentUserId()) || tenant() != tenant
                    || permissions.stream().noneMatch(a -> "ai:bot:query".equals(a.getAuthority()))
                    || permissions.stream().noneMatch(a -> "ai:bot:run".equals(a.getAuthority()))
                    || scheduled && permissions.stream().noneMatch(a -> "ai:bot:toggle".equals(a.getAuthority()))) {
                throw new BusinessException(403, "缺少岗位执行权限或业务查询权限");
            }
            var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                    .eq(AiAgentConfig::getAgentCode, bot.getTemplateCode()));
            if (config == null || !AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())
                    || !Integer.valueOf(1).equals(config.getStatus())) {
                throw new BusinessException(403, "岗位 Agent 已停用或不可用");
            }
            if (project(bot)) {
                project();
                if (!canBind() || !AssistantAccess.has("ai:mcp:debug")) {
                    throw new BusinessException(403, "缺少 GitHub 巡检的服务身份管理或调用权限");
                }
                services.checkAssignment(bot.getIdentityId(), bot.getIdentityRevision());
                return action.get();
            }
            var template = template(bot.getTemplateCode());
            if (!template.sourceTool().allowed()) throw new BusinessException(403, "缺少业务查询权限");
            var allowed = policy.codes(policy.find(tenant, config.getId(), 0));
            if (allowed != null && !allowed.containsAll(template.spec().toolCodes())) {
                throw new BusinessException(403, "岗位工具未获当前租户授权");
            }
            return action.get();
        });
    }
}
