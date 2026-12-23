package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.client.ModelHealthProbe;
import com.forge.modules.ai.client.OpenAiChatModelFactory;
import com.forge.modules.ai.dto.response.ModelListResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AiModelService;
import com.forge.modules.ai.service.AiModelResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * AI模型服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiModelServiceImpl implements AiModelService {

    private final AiSharedConfigAccess sharedConfigAccess;
    private final AiModelResolver modelResolver;
    private final ModelHealthProbe modelHealthProbe;
    private final OpenAiChatModelFactory modelFactory;
    private final AiModelConfigMapper modelConfigMapper;

    @Override
    public ModelListResponse getAvailableModels() {
        List<AiModelConfig> configs = getAllModelConfigs(AiModelTypes.TEXT).stream()
                .filter(config -> Integer.valueOf(1).equals(config.getStatus())).toList();
        ModelListResponse response = new ModelListResponse();
        response.setAvailable(!configs.isEmpty());
        List<ModelListResponse.ModelConfigResponse> models = new ArrayList<>();
        for (AiModelConfig config : configs) {
            ModelListResponse.ModelConfigResponse model = new ModelListResponse.ModelConfigResponse();
            model.setId(config.getId());
            model.setModelName(config.getModelName());
            model.setDisplayName(config.getModelName());
            model.setProvider(config.getProvider());
            model.setDescription(config.getRemark());
            model.setContextLength(config.getContextWindow());
            model.setPricingInput(config.getInputPrice() != null ? config.getInputPrice().doubleValue() : null);
            model.setPricingOutput(config.getOutputPrice() != null ? config.getOutputPrice().doubleValue() : null);
            model.setStatus(config.getStatus());
            models.add(model);
        }
        response.setModels(models);
        return response;
    }

    @Override
    public List<AiModelConfig> getAllModelConfigs() {
        return getAllModelConfigs(null);
    }

    @Override
    public List<AiModelConfig> getAllModelConfigs(String modelType) {
        LambdaQueryWrapper<AiModelConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(modelType != null, AiModelConfig::getModelType, modelType);
        wrapper.orderByAsc(AiModelConfig::getId);
        return modelConfigMapper.selectList(wrapper);
    }

    @Override
    public AiModelConfig getModelConfig(Long id) {
        return modelConfigMapper.selectById(id);
    }

    @Override
    public AiModelConfig getDefaultModel() {
        return modelResolver.resolveDefault();
    }

    @Override
    @Transactional
    public void updateModelStatus(Long id, Integer status) {
        sharedConfigAccess.requirePlatformWriter();
        if (!Integer.valueOf(0).equals(status) && !Integer.valueOf(1).equals(status)) {
            throw new BusinessException("模型启停状态无效");
        }
        int updated = modelConfigMapper.update(null, new LambdaUpdateWrapper<AiModelConfig>()
                .eq(AiModelConfig::getId, id).set(AiModelConfig::getStatus, status));
        if (updated == 0) {
            throw new BusinessException("模型配置不存在");
        }
    }

    @Override
    @Transactional
    public void setDefaultModel(Long id) {
        sharedConfigAccess.requirePlatformWriter();
        AiModelConfig config = modelConfigMapper.selectById(id);
        if (config == null) {
            throw new BusinessException("模型配置不存在");
        }

        if (!AiModelTypes.TEXT.equals(config.getModelType()) || !Integer.valueOf(1).equals(config.getStatus())) {
            throw new BusinessException("仅启用的文本模型可设为默认");
        }

        // 先取消当前默认模型
        LambdaQueryWrapper<AiModelConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AiModelConfig::getIsDefault, 1);
        List<AiModelConfig> defaultModels = modelConfigMapper.selectList(wrapper);
        for (AiModelConfig defaultModel : defaultModels) {
            defaultModel.setIsDefault(0);
            modelConfigMapper.updateById(defaultModel);
        }

        // 设置新的默认模型
        config.setIsDefault(1);
        modelConfigMapper.updateById(config);
    }

    @Override
    public void refreshModelCache() {
        sharedConfigAccess.requirePlatformWriter();
        // 模型目录已由 ai_model_config 表维护，刷新动作即重建实例缓存并探测全部模型状态
        refreshAllModelStatus();
    }

    /** 只修改显式传入的定价参数，生效时间与新价格同事务保存。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateModelConfig(Long id, AiModelConfig config) {
        sharedConfigAccess.requirePlatformWriter();
        AiModelConfig existing = modelConfigMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException("模型配置不存在");
        }
        // 只更新允许修改的字段
        if (config.getModelName() != null) {
            AiModelConfig byName = modelConfigMapper.selectByModelName(config.getModelName());
            if (byName != null && !byName.getId().equals(id)) {
                throw new BusinessException("模型名称已存在");
            }
            existing.setModelName(config.getModelName());
        }
        if (config.getModelCode() != null) {
            AiModelConfig byCode = modelConfigMapper.selectByModelCode(config.getModelCode());
            if (byCode != null && !byCode.getId().equals(id)) {
                throw new BusinessException("模型代码已存在");
            }
            existing.setModelCode(config.getModelCode());
        }
        if (config.getModelType() != null) {
            if (!config.getModelType().equals(existing.getModelType())) {
                requireSupportedModelType(config.getModelType());
                if (Integer.valueOf(1).equals(existing.getIsDefault()) && !AiModelTypes.TEXT.equals(config.getModelType())) {
                    throw new BusinessException("请先切换默认模型");
                }
                existing.setModelType(config.getModelType());
            }
        }
        if (config.getProvider() != null) {
            existing.setProvider(config.getProvider());
        }
        if (config.getApiEndpoint() != null) {
            existing.setApiEndpoint(config.getApiEndpoint());
        }
        if (config.getApiKey() != null) {
            // 空/掩码样式（接口脱敏回传）视为"不修改"；仅真实新值覆盖（回写时自动加密）
            String newKey = config.getApiKey().trim();
            if (!newKey.isBlank() && !newKey.startsWith("****")) {
                existing.setApiKey(newKey);
            }
        }
        if (config.getMaxTokens() != null) {
            existing.setMaxTokens(config.getMaxTokens());
        }
        if (config.getTemperature() != null) {
            existing.setTemperature(config.getTemperature());
        }
        if (config.getThinkingDisabled() != null) {
            existing.setThinkingDisabled(config.getThinkingDisabled());
        }
        validatePricing(config);
        if (config.getContextWindow() != null) existing.setContextWindow(config.getContextWindow());
        if (changed(config.getInputPrice(), existing.getInputPrice())
                || changed(config.getOutputPrice(), existing.getOutputPrice())) {
            if (config.getInputPrice() != null) existing.setInputPrice(config.getInputPrice());
            if (config.getOutputPrice() != null) existing.setOutputPrice(config.getOutputPrice());
            existing.setPriceTime(LocalDateTime.now());
        }
        existing.setHealthStatus(0);
        modelConfigMapper.updateById(existing);
    }

    @Override
    public AiModelConfig refreshModelStatus(Long id) {
        sharedConfigAccess.requirePlatformWriter();
        AiModelConfig config = modelConfigMapper.selectById(id);
        if (config == null) {
            throw new BusinessException("模型配置不存在");
        }
        return probeHealth(config);
    }

    @Override
    public List<AiModelConfig> refreshAllModelStatus() {
        sharedConfigAccess.requirePlatformWriter();
        return getAllModelConfigs().stream().map(this::probeHealth).toList();
    }

    /** 健康探测只更新健康字段。启停状态和探测期间修改的配置由管理员维护。 */
    private AiModelConfig probeHealth(AiModelConfig config) {
        modelFactory.evict(config.getId());
        int health = modelHealthProbe.probe(config) ? 1 : 2;
        modelConfigMapper.update(null, new LambdaUpdateWrapper<AiModelConfig>()
                .eq(AiModelConfig::getId, config.getId())
                .eq(config.getUpdateTime() != null, AiModelConfig::getUpdateTime, config.getUpdateTime())
                .set(AiModelConfig::getHealthStatus, health));
        config.setHealthStatus(health);
        return config;
    }

    /** 新配置只能登记已实现调用通路的能力。 */
    /** 新模型从首次配置时间开始计价，未配置的单价沿用数据库的未定价标记。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addModelConfig(AiModelConfig config) {
        sharedConfigAccess.requirePlatformWriter();
        if (config.getModelName() == null || config.getModelName().isBlank()) {
            throw new BusinessException("模型名称不能为空");
        }
        // 检查模型名称是否已存在
        AiModelConfig existing = modelConfigMapper.selectByModelName(config.getModelName());
        if (existing != null) {
            throw new BusinessException("模型名称已存在");
        }
        if (config.getModelCode() == null || config.getModelCode().isBlank()) {
            throw new BusinessException("模型代码不能为空");
        }
        AiModelConfig byCode = modelConfigMapper.selectByModelCode(config.getModelCode());
        if (byCode != null) {
            throw new BusinessException("模型代码已存在");
        }
        if (config.getModelType() == null || config.getModelType().isBlank()) {
            config.setModelType(AiModelTypes.TEXT);
        }
        // 新建时同样拒绝界面掩码，否则加密后无法凭存在性区分真实凭据。
        if (config.getApiKey() != null && (config.getApiKey().isBlank() || config.getApiKey().strip().startsWith("****"))) {
            config.setApiKey(null);
        }
        requireSupportedModelType(config.getModelType());
        config.setStatus(1);
        config.setHealthStatus(0);
        config.setIsDefault(0);
        if (config.getMaxTokens() == null) {
            config.setMaxTokens(4096);
        }
        if (config.getTemperature() == null) {
            config.setTemperature(new BigDecimal("0.7"));
        }
        validatePricing(config);
        config.setPriceTime(LocalDateTime.now());
        modelConfigMapper.insert(config);
    }

    @Override
    @Transactional
    public void deleteModelConfig(Long id) {
        sharedConfigAccess.requirePlatformWriter();
        AiModelConfig config = modelConfigMapper.selectById(id);
        if (config == null) {
            throw new BusinessException("模型配置不存在");
        }
        if (config.getIsDefault() == 1) {
            throw new BusinessException("不能删除默认模型");
        }
        modelConfigMapper.deleteById(id);
    }

    /** 空值保留旧价，显式 0 标记待计价。拒绝会被数据库截断或舍入的金额。 */
    private void validatePricing(AiModelConfig config) {
        if (config.getContextWindow() != null && config.getContextWindow() <= 0) {
            throw new BusinessException("上下文窗口必须大于零");
        }
        for (BigDecimal price : new BigDecimal[]{config.getInputPrice(), config.getOutputPrice()}) {
            if (price != null && (price.signum() < 0 || price.compareTo(BigDecimal.valueOf(10000)) >= 0
                    || price.stripTrailingZeros().scale() > 6)) throw new BusinessException("模型单价需在 0 至 9999.999999 之间，最多六位小数");
        }
    }

    private boolean changed(BigDecimal input, BigDecimal current) {
        return input != null && (current == null || current.compareTo(input) != 0);
    }

    private void requireSupportedModelType(String modelType) {
        if (!AiModelTypes.supportsChat(modelType)) {
            throw new BusinessException("当前仅支持文本生成和多模态理解模型");
        }
    }
}
