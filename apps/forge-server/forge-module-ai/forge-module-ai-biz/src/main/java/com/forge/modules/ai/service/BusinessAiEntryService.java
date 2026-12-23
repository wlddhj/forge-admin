package com.forge.modules.ai.service;

import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.net.URI;

/** 聚合平台部署、管理意愿与模型配置。只访问本地配置，不探测模型或改变 Agent 的模型绑定。 */
@Service
@RequiredArgsConstructor
public class BusinessAiEntryService implements BusinessAiEntryPolicy {

    private final AiModuleConfig deployment;
    private final SysConfigService settings;
    private final AiModelConfigMapper models;
    private final AiSharedConfigAccess access;

    /** 仅供模型管理页使用。manualEnabled 为 null 表示内置参数缺失或非法，禁止写入。 */
    public record Setting(Boolean manualEnabled, boolean deploymentEnabled, boolean hasConfiguredTextModel,
                          boolean businessAiEnabled, boolean canEdit) {}

    @Override
    public boolean enabled() {
        return Boolean.TRUE.equals(deployment.getEnabled())
                && Boolean.TRUE.equals(settings.businessAiPreference()) && hasConfiguredTextModel();
    }

    /** 分别展示持久化意愿与实际生效条件。可编辑性同时取决于权限和平台身份。 */
    public Setting setting() {
        Boolean manual = settings.businessAiPreference();
        boolean deployed = Boolean.TRUE.equals(deployment.getEnabled());
        boolean configured = hasConfiguredTextModel();
        var auth = SecurityHelper.getAuthentication();
        boolean editable = manual != null && access.canWritePlatform() && auth != null
                && auth.getAuthorities().stream().anyMatch(a -> "ai:model:config".equals(a.getAuthority()));
        return new Setting(manual, deployed, configured, deployed && Boolean.TRUE.equals(manual) && configured, editable);
    }

    /** 控制器校验模型权限后再检查平台身份，系统参数事务成功提交后重读实际状态。 */
    public Setting update(boolean expected, boolean enabled) {
        access.requirePlatformWriter();
        settings.changeBusinessAiPreference(expected, enabled);
        return setting();
    }

    private boolean hasConfiguredTextModel() {
        return models.businessTextCandidates().stream().anyMatch(BusinessAiEntryService::configured);
    }

    private static boolean configured(AiModelConfig model) {
        if (model.getModelCode() == null || model.getModelCode().isBlank() || model.getApiEndpoint() == null) {
            return false;
        }
        try {
            URI endpoint = URI.create(model.getApiEndpoint().strip());
            return endpoint.getHost() != null && endpoint.getPort() <= 65535 && endpoint.getPort() != 0
                    && ("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme()));
        } catch (IllegalArgumentException ignored) {
            // 单个存量地址损坏不能影响其他候选，禁止记录可能含有凭据的地址。
            return false;
        }
    }
}
