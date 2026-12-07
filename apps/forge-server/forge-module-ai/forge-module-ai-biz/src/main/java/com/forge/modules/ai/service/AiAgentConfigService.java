package com.forge.modules.ai.service;

import com.forge.modules.ai.entity.AiAgentConfig;

import java.util.List;

/**
 * 全局 AI Agent 配置服务
 */
public interface AiAgentConfigService {

    /** 查询允许从对话入口使用的启用配置。 */
    List<AiAgentConfig> listEnabled();

    /** 查询共享配置目录，包括业务入口的配置。 */
    List<AiAgentConfig> listAll();

    /** 根据全局配置 ID 查询，缺失时返回 null。 */
    AiAgentConfig getById(Long id);

    /**
     * 更新全局可配置项，多租户部署时仅允许平台管理员修改。
     */
    void update(Long id, AiAgentConfig config);
}
