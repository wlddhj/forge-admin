package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Capabilities;
import com.forge.modules.ai.entity.AiBot;

/** 本地业务只读策略。工具实际读取时再次以负责人身份校验租户白名单和来源权限。 */
record LocalBotExecutor<R>(LocalBotTemplate<R> template, AgentAccessPolicy policy)
        implements BotExecutor<LocalBotTemplate.Access, R> {
    @Override public String sourceName() { return template.spec().tools().getFirst().title(); }
    @Override public int leaseSeconds() { return 120; }
    @Override public boolean visible() { return true; }

    @Override
    public Capabilities capabilities() {
        var report = template.report();
        return new Capabilities(false, report != null, report == null ? null : report.permissionLabel(),
                report == null ? null : report.metricLabel());
    }

    @Override
    public boolean canOpen(long tenant, long config) {
        if (!template.sourceTool().allowed()) return false;
        var allowed = policy.codes(policy.find(tenant, config, 0));
        return allowed == null || allowed.containsAll(template.spec().toolCodes());
    }

    @Override
    public void configure(Long identity, Integer revision) {
        if (identity != null || revision != null) throw new BusinessException(400, "本地巡检不能绑定服务身份");
    }

    @Override
    public void authorize(AiBot bot, long config) {
        configure(bot.getIdentityId(), bot.getIdentityRevision());
        if (!canOpen(bot.getTenantId(), config)) throw new BusinessException(403, "缺少业务查询权限或租户工具授权");
    }

    @Override
    public LocalBotTemplate.Access prepare(BotAttempt attempt) {
        return new LocalBotTemplate.Access(attempt.guard(), () -> attempt.authorized(template.sourceTool()::read));
    }
}
