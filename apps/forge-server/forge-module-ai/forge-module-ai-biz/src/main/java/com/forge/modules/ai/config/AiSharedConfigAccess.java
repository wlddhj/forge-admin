package com.forge.modules.ai.config;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 校验所有租户共享的 AI 配置的写权限。调用入口仍校验各自的功能权限。 */
@Component
@RequiredArgsConstructor
public class AiSharedConfigAccess {

    private final TenantProperties tenantProperties;

    /** 多租户部署仅允许平台管理员写入全局配置。 */
    public void requirePlatformWriter() {
        UserContext user = UserContext.get();
        if (Boolean.TRUE.equals(tenantProperties.getEnable()) && (user == null || !user.isPlatformAdmin())) {
            throw new BusinessException(403, "仅平台管理员可修改共享 AI 配置");
        }
    }
}
