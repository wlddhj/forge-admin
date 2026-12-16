package com.forge.modules.ai.service;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.core.context.TenantContextHolder;

/** 个人会话、文档、附件及运行历史的归属规则。租户任务的共享明细另由 JobAccess 核验。 */
public final class AiPersonalAccess {

    private AiPersonalAccess() {
    }

    /** 仅保留历史类型 1 在所属租户内的豁免，不将平台或租户管理身份转为个人数据访问权。 */
    public static boolean hasLegacyAccess() {
        var user = UserContext.get();
        Long tenant = TenantContextHolder.getTenantId();
        return user != null && user.isLegacyAdmin() && user.getUserId() != null && user.getUserId() > 0
                && !TenantContextHolder.isIgnore() && (tenant == null || tenant.equals(user.getTenantId()));
    }

    /** 个人资源必须有真实所有者。空标识和后台任务的 0 均不能相互匹配。 */
    public static boolean canAccess(Long owner) {
        return hasLegacyAccess() || (owner != null && owner > 0 && owner.equals(SecurityHelper.getCurrentUserId()));
    }

    /** 列表仅按登录身份过滤，缺少可用身份时拒绝查询，不能回落为系统任务或无条件查询。 */
    public static Long requireUserId() {
        Long userId = SecurityHelper.getCurrentUserId();
        if (userId == null || userId <= 0) {
            throw new BusinessException(403, "缺少个人资源查询身份");
        }
        return userId;
    }
}
