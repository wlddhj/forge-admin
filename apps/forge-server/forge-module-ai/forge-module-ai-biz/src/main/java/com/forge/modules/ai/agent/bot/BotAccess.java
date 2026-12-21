package com.forge.modules.ai.agent.bot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Capabilities;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotDtos.Template;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiBot;
import com.forge.modules.ai.entity.AiBotReport;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** 岗位只能由本人维护、执行和读取。后台扫描只能用库内身份，跨线程后重新加载权限。 */
@Component
@RequiredArgsConstructor
public class BotAccess {
    private final TenantProperties tenants;
    private final TenantApi tenantApi;
    private final AiBotMapper bots;
    private final AiAgentConfigMapper configs;
    private final BotTemplateRegistry registry;
    private final AssistantToolAccess identities;

    /** 仅展示部署过且当前身份可见的模板元数据，实际权限在每次操作时重新判断。 */
    public List<Template> templates() {
        tenant();
        return registry.visible();
    }

    /** 任务中心仅展示仍可见的模板能力。缺失时保留历史摘要，不推测执行方式或开放操作。 */
    public Capabilities capabilities(String code) {
        var executor = registry.find(code);
        return executor == null || !executor.visible() ? null : executor.capabilities();
    }

    /** 应用中心在核对应用权限后复用本岗位的业务来源资格，不执行查询。 */
    public boolean canOpen(long tenant, AiAgentConfig config) {
        var executor = registry.find(config.getAgentCode());
        return executor != null && AssistantAccess.has("ai:bot:query", "ai:bot:edit")
                && executor.canOpen(tenant, config.getId());
    }

    /** 绑定时以模板决定执行策略，禁止由客户端传入的身份字段决定。 */
    void configure(Settings input) {
        registry.require(input.templateCode()).configure(input.identityId(), input.identityRevision());
    }

    BotExecutor<?, ?> executor(String code) { return registry.find(code); }

    LocalBotTemplate<?> report(String code) { return registry.report(code); }

    List<String> reportCodes() { return registry.reportCodes(); }

    /** 登录入口强制选择业务租户，单租户部署统一为 1。 */
    public long tenant() { return TenantSkillScope.checkUser(tenants); }

    /** 任何用户请求都同时限定租户和负责人，避免通过编号探测其他岗位。 */
    public AiBot owned(long id, boolean lock) {
        return lookup(id, tenant(), UserContext.getCurrentUserId(), lock);
    }

    /** 仅供可信调度队列使用。行锁串行化同一实例的窗口、改配、尝试和预算。 */
    AiBot locked(long id, long tenant) { return lookup(id, tenant, null, true); }

    /** 仅按已限定租户的汇报事件核对岗位，兼容没有登录人的异步投递，禁止使用请求中的归属。 */
    AiBot reportSource(AiBotReport row) {
        if (!Objects.equals(row.getTenantId(), TenantSkillScope.current(tenants))) {
            throw new BusinessException(404, "汇报不存在");
        }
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
            return asOperator(bot, false, () -> bots.matchingAttempt(bot, executionId) == 1);
        } catch (BusinessException denied) {
            return false;
        }
    }

    /** 复核当前负责人仍有管理、运行及业务权限。个人登录态只用于岗位控制和业务运行归属，不作为 MCP 访问凭证。 */
    <T> T asOperator(AiBot bot, boolean scheduled, Supplier<T> action) {
        long tenant = bot.getTenantId();
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        // 单租户 HTTP 请求可没有租户头，工作线程始终显式携带业务租户。
        Long context = TenantContextHolder.getTenantId();
        if (context != null && context != tenant) throw new BusinessException(403, "岗位租户不匹配");
        return identities.asCaller(ToolExecutionContext.of(bot.getOwnerId(), context), () -> {
            if (!Objects.equals(bot.getOwnerId(), UserContext.getCurrentUserId()) || tenant() != tenant
                    || !AssistantAccess.has("ai:bot:query", "ai:bot:run")
                    || scheduled && !AssistantAccess.has("ai:bot:toggle")) {
                throw new BusinessException(403, "缺少岗位执行权限或业务查询权限");
            }
            var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                    .eq(AiAgentConfig::getAgentCode, bot.getTemplateCode()));
            if (config == null || !AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())
                    || !Integer.valueOf(1).equals(config.getStatus())) {
                throw new BusinessException(403, "岗位 Agent 已停用或不可用");
            }
            registry.require(bot.getTemplateCode()).authorize(bot, config.getId());
            return action.get();
        });
    }
}
