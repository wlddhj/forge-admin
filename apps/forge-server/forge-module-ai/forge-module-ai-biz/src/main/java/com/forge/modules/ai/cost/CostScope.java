package com.forge.modules.ai.cost;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 账单不接受客户端指定的租户。单租户固定为 1，多租户禁止在忽略隔离的上下文读取。 */
@Component
@RequiredArgsConstructor
public class CostScope {
    private final TenantProperties tenants;

    /** 后台任务和跨线程模型调用使用服务端冻结的租户。 */
    public long tenant(Long captured) {
        if (!Boolean.TRUE.equals(tenants.getEnable())) return 1L;
        if (captured == null || captured <= 0) throw new BusinessException(403, "缺少模型调用租户");
        return captured;
    }

    /** 当前登录人只能查询本租户，平台管理员可先切换到业务租户。 */
    public long current() {
        var user = UserContext.get();
        long tenant = tenant(TenantContextHolder.getTenantId());
        if (user == null || user.getUserId() == null || user.getUserId() <= 0
                || Boolean.TRUE.equals(tenants.getEnable()) && (TenantContextHolder.isIgnore()
                || !user.isPlatformAdmin() && !Long.valueOf(tenant).equals(user.getTenantId()))) {
            throw new BusinessException(403, "无权访问当前租户账单");
        }
        return tenant;
    }
}
