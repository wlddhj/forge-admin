package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 模型解析器。显式配置必须匹配启用状态和所需能力，省略时使用已配置的默认策略。
 */
@Component
@RequiredArgsConstructor
public class AiModelResolver {

    private final AiModelConfigMapper modelConfigMapper;
    private final AiModuleConfig aiModuleConfig;
    private static final Set<String> GLM_LOW_EFFORT_MODELS = Set.of(
            "glm-5.3", "glm-5.3-flash", "glm-5.3-flashx", "glm-5.3-flashx-legal", "glm-5.4");

    /** 对已适配的快速生成模型返回本次调用的配置副本，共享模型及其他运行继续使用原配置。 */
    public AiModelConfig forFastResponse(AiModelConfig model) {
        if (!"glm".equalsIgnoreCase(model.getProvider())) {
            return model;
        }
        String code = Objects.toString(model.getModelCode(), "").toLowerCase(Locale.ROOT);
        boolean lowEffort = GLM_LOW_EFFORT_MODELS.contains(code);
        boolean disableThinking = "glm-4.7-flashx".equals(code) && !Integer.valueOf(1).equals(model.getThinkingDisabled());
        if (!lowEffort && !disableThinking) {
            return model;
        }
        var scoped = new AiModelConfig();
        BeanUtils.copyProperties(model, scoped);
        // GLM-5.3 系列与 GLM-5.4 强制思考，快速调用应明确使用 low 档。
        scoped.setThinkingDisabled(lowEffort ? 0 : 1);
        scoped.setReasoningEffort(lowEffort ? "low" : null);
        return scoped;
    }

    /** 返回显式输出上限或模块默认值，供阶段裁剪和能力预览使用。 */
    public Integer outputTokenLimit(AiModelConfig model) {
        Integer configured = model.getMaxTokens();
        return configured == null || configured < 1 ? aiModuleConfig.getModels().getDefaultMaxTokens() : configured;
    }

    /** 阶段预算只能收紧模型的输出上限，租户共享的模型配置保持独立。 */
    public AiModelConfig withOutputTokenLimit(AiModelConfig model, int limit) {
        Integer configured = outputTokenLimit(model);
        if (configured != null && configured > 0 && configured <= limit) return model;
        var scoped = new AiModelConfig();
        BeanUtils.copyProperties(model, scoped);
        scoped.setMaxTokens(limit);
        return scoped;
    }

    /**
     * 解析请求对应的模型配置；无任何可用模型时返回 null
     */
    public AiModelConfig resolve(ChatRequest request) {
        if (!Boolean.TRUE.equals(aiModuleConfig.getEnabled())) {
            return null;
        }
        String requiredType = request.getImages() == null || request.getImages().isEmpty()
                ? AiModelTypes.TEXT : AiModelTypes.MULTIMODAL;
        if (request.getModelId() != null) {
            AiModelConfig bound = modelConfigMapper.selectById(request.getModelId());
            return bound != null && Integer.valueOf(1).equals(bound.getStatus())
                    && requiredType.equals(bound.getModelType()) ? bound : null;
        }
        if (request.getModelName() != null && !request.getModelName().isBlank()) {
            return resolveKey(request.getModelName(), requiredType);
        }
        return resolveDefault(requiredType);
    }

    /** 使用管理员选择的默认文本模型，兼容未设置管理端默认模型的部署。 */
    public AiModelConfig resolveDefault() {
        return Boolean.TRUE.equals(aiModuleConfig.getEnabled()) ? resolveDefault(AiModelTypes.TEXT) : null;
    }

    /** 文本与 Agent 节点共享管理员默认、配置默认、首个启用兼容模型的选择顺序。 */
    public AiModelConfig resolveDefault(String requiredType) {
        if (!Boolean.TRUE.equals(aiModuleConfig.getEnabled()) || !AiModelTypes.supportsChat(requiredType)) {
            return null;
        }
        AiModelConfig selected = modelConfigMapper.selectOne(enabled(requiredType)
                .eq(AiModelConfig::getIsDefault, 1).orderByAsc(AiModelConfig::getId).last("LIMIT 1"));
        if (selected != null) {
            return selected;
        }
        String defaultKey = aiModuleConfig.getModels().getDefaultModel();
        if (defaultKey != null && !defaultKey.isBlank()) {
            selected = resolveKey(defaultKey, requiredType);
        }
        return selected != null ? selected : modelConfigMapper.selectOne(enabled(requiredType)
                .orderByAsc(AiModelConfig::getId).last("LIMIT 1"));
    }

    private AiModelConfig resolveKey(String key, String requiredType) {
        return modelConfigMapper.selectOne(enabled(requiredType)
                .and(where -> where.eq(AiModelConfig::getModelName, key).or().eq(AiModelConfig::getModelCode, key))
                .orderByAsc(AiModelConfig::getId).last("LIMIT 1"));
    }

    private LambdaQueryWrapper<AiModelConfig> enabled(String type) {
        return new LambdaQueryWrapper<AiModelConfig>()
                .eq(AiModelConfig::getStatus, 1)
                .eq(AiModelConfig::getModelType, type);
    }
}
