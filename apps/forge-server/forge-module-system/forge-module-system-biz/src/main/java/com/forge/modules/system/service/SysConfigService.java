package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.system.dto.config.ConfigQueryRequest;
import com.forge.modules.system.dto.config.ConfigRequest;
import com.forge.modules.system.dto.config.ConfigResponse;

import java.util.List;

/** 平台共享配置。业务 AI 手动开关在列表只读，仅允许模型配置入口修改。 */
public interface SysConfigService {
    String BUSINESS_AI_ENTRY = "ai.business.entry.enabled";

    /** 逐次从库读取手动意愿，缺失、被禁用或格式异常返回 null。 */
    Boolean businessAiPreference();

    /** 由模型设置入口完成平台和操作权限校验后调用。旧值不一致返回 409。 */
    void changeBusinessAiPreference(boolean expected, boolean enabled);

    /** 分页查询配置。业务 AI 入口只展示手动开关，异常时值为空，不包含模型及部署信息。 */
    Page<ConfigResponse> pageConfigs(ConfigQueryRequest request);
    List<String> listGroups();
    ConfigResponse getConfigDetail(Long id);
    String getConfigValueByKey(String configKey);
    boolean updateValueByKey(String configKey, String configValue);
    void addConfig(ConfigRequest request);
    void updateConfig(ConfigRequest request);
    void deleteConfigs(List<Long> ids);
}
