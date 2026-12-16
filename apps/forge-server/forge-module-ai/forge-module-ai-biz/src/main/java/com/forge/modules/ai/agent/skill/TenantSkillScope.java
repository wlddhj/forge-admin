package com.forge.modules.ai.agent.skill;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;

/** 租户技能使用明确的当前租户，平台分发以外的接口不接收租户参数。 */
public final class TenantSkillScope {
    private TenantSkillScope() {}

    /** 后台运行可没有登录用户。多租户部署必须有有效上下文且不能绕过拦截器。 */
    public static long current(TenantProperties properties) {
        Long tenant = TenantContextHolder.getTenantId();
        if (!Boolean.TRUE.equals(properties.getEnable())) return 1L;
        if (tenant == null || tenant <= 0 || TenantContextHolder.isIgnore()) {
            throw new BusinessException(403, "请选择有效租户后再操作技能");
        }
        return tenant;
    }

    /** 登录入口再核对用户与当前租户，平台用户可按既有切换规则进入指定租户。 */
    public static long checkUser(TenantProperties properties) {
        long tenant = current(properties);
        var user = UserContext.get();
        if (user == null || user.getUserId() == null || user.getUserId() <= 0
                || Boolean.TRUE.equals(properties.getEnable()) && !user.isPlatformAdmin()
                && !Long.valueOf(tenant).equals(user.getTenantId())) {
            throw new BusinessException(403, "无权访问当前租户的技能");
        }
        return tenant;
    }
}
