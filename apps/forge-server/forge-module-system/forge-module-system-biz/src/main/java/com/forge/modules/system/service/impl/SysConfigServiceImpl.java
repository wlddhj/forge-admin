package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.exception.BusinessException;
import com.forge.modules.system.dto.config.ConfigQueryRequest;
import com.forge.modules.system.dto.config.ConfigRequest;
import com.forge.modules.system.dto.config.ConfigResponse;
import com.forge.modules.system.entity.SysConfig;
import com.forge.modules.system.mapper.SysConfigMapper;
import com.forge.modules.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.List;
import java.util.stream.Collectors;

/** 维护共享参数。业务 AI 保留键仅在列表展示手动状态，写入始终走模型配置。 */
@Service
@RequiredArgsConstructor
public class SysConfigServiceImpl extends ServiceImpl<SysConfigMapper, SysConfig> implements SysConfigService {

    private final SysConfigMapper sysConfigMapper;

    @Override
    public Boolean businessAiPreference() {
        return parseBusinessAiPreference(lambdaQuery().eq(SysConfig::getConfigKey, BUSINESS_AI_ENTRY).one());
    }

    /** 列表和模型配置共用校验规则，直接解析当前行，避免列表逐行查库。 */
    private static Boolean parseBusinessAiPreference(SysConfig row) {
        // MySQL 排序规则可能忽略大小写和尾部空格，只有规范键值可以打开入口。
        if (row == null || !BUSINESS_AI_ENTRY.equals(row.getConfigKey())
                || !Integer.valueOf(1).equals(row.getIsSystem()) || !Integer.valueOf(1).equals(row.getStatus())) {
            return null;
        }
        if ("true".equals(row.getConfigValue())) {
            return Boolean.TRUE;
        }
        return "false".equals(row.getConfigValue()) ? Boolean.FALSE : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "sysConfig", key = "'" + BUSINESS_AI_ENTRY + "'")
    public void changeBusinessAiPreference(boolean expected, boolean enabled) {
        Boolean current = businessAiPreference();
        if (current == null) {
            throw new BusinessException(409, "业务 AI 参数异常，请检查升级脚本及内置配置");
        }
        if (current != expected) {
            throw new BusinessException(409, "业务 AI 入口设置已变化，请刷新后重试");
        }
        if (expected == enabled) {
            return;
        }
        // 条件写入阻止从旧页面覆盖刚保存的意愿，通用配置缓存不参与判定。
        boolean changed = lambdaUpdate().eq(SysConfig::getConfigKey, BUSINESS_AI_ENTRY)
                .eq(SysConfig::getIsSystem, 1).eq(SysConfig::getStatus, 1)
                .eq(SysConfig::getConfigValue, Boolean.toString(expected))
                .set(SysConfig::getConfigValue, Boolean.toString(enabled)).update();
        if (!changed) {
            throw new BusinessException(409, "业务 AI 入口设置已变化，请刷新后重试");
        }
    }

    private static boolean reserved(String key) {
        // 覆盖大小写、空白、全角及带重音的同形键。按键写入再由数据库按列排序规则排除。
        return key != null && BUSINESS_AI_ENTRY.equalsIgnoreCase(Normalizer.normalize(key, Normalizer.Form.NFKD)
                .replaceAll("[\\p{M}\\p{Cf}]", "").strip());
    }

    private static void requireGenericKey(String key) {
        if (reserved(key)) {
            throw new BusinessException(403, "请在 AI 管理的模型配置页维护业务 AI 入口");
        }
    }

    // config_value 由各类型共用，只有布尔配置限制为两个小写字符串。
    private static void validateConfigValue(String type, String value) {
        if ("boolean".equalsIgnoreCase(StrUtil.trim(type)) && !"true".equals(value) && !"false".equals(value)) {
            throw new BusinessException(400, "布尔配置值只能是 true 或 false");
        }
    }

    @Override
    public Page<ConfigResponse> pageConfigs(ConfigQueryRequest request) {
        Page<SysConfig> page = new Page<>(request.getPageNum(), request.getPageSize());

        LambdaQueryWrapper<SysConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(request.getConfigName()), SysConfig::getConfigName, request.getConfigName())
                .like(StrUtil.isNotBlank(request.getConfigKey()), SysConfig::getConfigKey, request.getConfigKey())
                .eq(StrUtil.isNotBlank(request.getConfigGroup()), SysConfig::getConfigGroup, request.getConfigGroup())
                .eq(request.getStatus() != null, SysConfig::getStatus, request.getStatus())
                .orderByDesc(SysConfig::getCreateTime);

        Page<SysConfig> configPage = sysConfigMapper.selectPage(page, wrapper);

        Page<ConfigResponse> responsePage = new Page<>();
        responsePage.setCurrent(configPage.getCurrent());
        responsePage.setSize(configPage.getSize());
        responsePage.setTotal(configPage.getTotal());
        responsePage.setRecords(configPage.getRecords().stream()
                .map(config -> convertToResponse(config, true))
                .collect(Collectors.toList()));

        return responsePage;
    }

    @Override
    public List<String> listGroups() {
        return lambdaQuery()
                .select(SysConfig::getConfigGroup)
                .isNotNull(SysConfig::getConfigGroup)
                .ne(SysConfig::getConfigGroup, "")
                .orderByAsc(SysConfig::getConfigGroup)
                .list()
                .stream()
                .map(SysConfig::getConfigGroup)
                .distinct()
                .collect(Collectors.toList());
    }

    @Override
    public ConfigResponse getConfigDetail(Long id) {
        SysConfig config = getById(id);
        if (config == null) {
            throw new BusinessException(404, "配置不存在");
        }
        return convertToResponse(config, false);
    }

    @Override
    @Cacheable(value = "sysConfig", key = "#configKey", unless = "#result == null")
    public String getConfigValueByKey(String configKey) {
        SysConfig config = lambdaQuery()
                .eq(SysConfig::getConfigKey, configKey)
                .ne(SysConfig::getConfigKey, BUSINESS_AI_ENTRY)
                .eq(SysConfig::getStatus, 1)
                .one();
        return config != null ? config.getConfigValue() : null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "sysConfig", key = "#configKey")
    public boolean updateValueByKey(String configKey, String configValue) {
        requireGenericKey(configKey);
        // 按键写入时调用方不传类型，锁住原记录，防止校验后被并发切换类型。
        SysConfig config = lambdaQuery().select(SysConfig::getId, SysConfig::getConfigType)
                .eq(SysConfig::getConfigKey, configKey)
                .ne(SysConfig::getConfigKey, BUSINESS_AI_ENTRY)
                .last("FOR UPDATE").one();
        if (config == null) {
            return false;
        }
        validateConfigValue(config.getConfigType(), configValue);
        return lambdaUpdate().eq(SysConfig::getId, config.getId())
                .set(SysConfig::getConfigValue, configValue)
                .update();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "sysConfig", allEntries = true)
    public void addConfig(ConfigRequest request) {
        requireGenericKey(request.getConfigKey());
        validateConfigValue(request.getConfigType(), request.getConfigValue());
        if (lambdaQuery().eq(SysConfig::getConfigKey, request.getConfigKey()).exists()) {
            throw new BusinessException(400, "配置键已存在");
        }

        SysConfig config = new SysConfig();
        BeanUtil.copyProperties(request, config);
        save(config);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @Caching(evict = {
            @CacheEvict(value = "sysConfig", key = "#request.configKey"),
            @CacheEvict(value = "sysConfig", allEntries = true)
    })
    public void updateConfig(ConfigRequest request) {
        // 同一事务内按锁定的原键和类型校验，避免并发按键写入时类型发生变化。
        SysConfig config = lambdaQuery().eq(SysConfig::getId, request.getId()).last("FOR UPDATE").one();
        if (config == null) {
            throw new BusinessException(404, "配置不存在");
        }

        requireGenericKey(config.getConfigKey());
        requireGenericKey(request.getConfigKey());
        // 显式传 null 时 MyBatis-Plus 不更新类型，仍按原类型校验。
        String type = request.getConfigType() == null ? config.getConfigType() : request.getConfigType();
        validateConfigValue(type, request.getConfigValue());
        if (!config.getConfigKey().equals(request.getConfigKey())) {
            if (lambdaQuery().eq(SysConfig::getConfigKey, request.getConfigKey()).exists()) {
                throw new BusinessException(400, "配置键已存在");
            }
        }

        BeanUtil.copyProperties(request, config);
        updateById(config);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "sysConfig", allEntries = true)
    public void deleteConfigs(List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        // 一次检查整批，拒绝混入保留键时的部分删除。
        if (lambdaQuery().in(SysConfig::getId, ids).eq(SysConfig::getConfigKey, BUSINESS_AI_ENTRY).exists()) {
            throw new BusinessException(403, "不能删除业务 AI 入口配置");
        }
        removeByIds(ids);
    }

    private ConfigResponse convertToResponse(SysConfig config, boolean listView) {
        ConfigResponse response = new ConfigResponse();
        BeanUtil.copyProperties(config, response);
        if (reserved(config.getConfigKey())) {
            // 仅配置列表可以展示规范的手动开关，编辑详情和异常记录均不回传原值。
            Boolean manual = listView ? parseBusinessAiPreference(config) : null;
            response.setConfigValue(manual == null ? null : manual.toString());
        }
        return response;
    }
}
