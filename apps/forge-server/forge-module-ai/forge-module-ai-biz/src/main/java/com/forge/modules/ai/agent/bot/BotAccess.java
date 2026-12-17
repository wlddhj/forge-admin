package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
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

    /** 只接受随代码发布、仅使用一项只读业务工具且不会创建审批的岗位。 */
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
        return catalog.definitions().stream().filter(BotTemplate.class::isInstance)
                .map(bean -> template(bean.spec().code()).spec())
                .map(s -> new Template(s.code(), s.name(), s.prompt(), s.tools().getFirst().title(), s.timeoutSeconds()))
                .toList();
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
    public boolean canUse(long botId) {
        try {
            return asOwner(owned(botId, false), false, template -> true);
        } catch (BusinessException denied) {
            return false;
        }
    }

    /** 以最新身份运行，定时任务还必须保留启停权限。撤权后的历史草稿同样禁止读取。 */
    public <T> T asOwner(AiBot bot, boolean scheduled, Function<BotTemplate<?>, T> action) {
        long tenant = bot.getTenantId();
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        // 单租户 HTTP 请求可没有租户头，工作线程始终显式携带业务租户。
        Long context = TenantContextHolder.getTenantId();
        if (context != null && context != tenant) throw new BusinessException(403, "岗位租户不匹配");
        return identities.asCaller(ToolExecutionContext.of(bot.getOwnerId(), context), () -> {
            var template = template(bot.getTemplateCode());
            var permissions = SecurityContextHolder.getContext().getAuthentication().getAuthorities();
            if (!Objects.equals(bot.getOwnerId(), UserContext.getCurrentUserId()) || tenant() != tenant
                    || permissions.stream().noneMatch(a -> "ai:bot:query".equals(a.getAuthority()))
                    || permissions.stream().noneMatch(a -> "ai:bot:run".equals(a.getAuthority()))
                    || scheduled && permissions.stream().noneMatch(a -> "ai:bot:toggle".equals(a.getAuthority()))
                    || !template.sourceTool().allowed()) {
                throw new BusinessException(403, "缺少岗位执行权限或业务查询权限");
            }
            var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                    .eq(AiAgentConfig::getAgentCode, template.spec().code()));
            if (config == null || !AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())
                    || !Integer.valueOf(1).equals(config.getStatus())) {
                throw new BusinessException(403, "岗位 Agent 已停用或不可用");
            }
            var allowed = policy.codes(policy.find(tenant, config.getId(), 0));
            if (allowed != null && !allowed.containsAll(template.spec().toolCodes())) {
                throw new BusinessException(403, "岗位工具未获当前租户授权");
            }
            return action.apply(template);
        });
    }
}
