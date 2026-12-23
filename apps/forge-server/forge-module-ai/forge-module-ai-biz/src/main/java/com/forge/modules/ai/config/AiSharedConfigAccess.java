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

    /** 设置页只读提示与实际写入共用平台身份判断，功能权限另行校验。 */
    public boolean canWritePlatform() {
        UserContext user = UserContext.get();
        return !Boolean.TRUE.equals(tenantProperties.getEnable()) || (user != null && user.isPlatformAdmin());
    }

    /** 多租户部署仅允许平台管理员写入全局配置。 */
    public void requirePlatformWriter() {
        if (!canWritePlatform()) {
            throw new BusinessException(403, "仅平台管理员可修改共享 AI 配置");
        }
    }
}
