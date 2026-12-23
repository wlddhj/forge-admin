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

    /** 读取已启用的普通配置。布尔值为字符串 true 或 false，未命中时返回 null。 */
    String getConfigValueByKey(String configKey);

    /** 按现有类型更新配置值，键不存在时返回 false。布尔值仅允许字符串 true 或 false。 */
    boolean updateValueByKey(String configKey, String configValue);

    /** 新增普通配置，布尔值不符合约定时拒绝写入。 */
    void addConfig(ConfigRequest request);

    /** 按 ID 编辑普通配置，切换类型时按新类型校验配置值。 */
    void updateConfig(ConfigRequest request);

    void deleteConfigs(List<Long> ids);
}
