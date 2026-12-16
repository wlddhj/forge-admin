package com.forge.modules.ai.service;

import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentSkillsResponse;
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

    /** 返回共享配置的可用技能目录与当前绑定。多租户部署仅平台管理员可查。 */
    AgentSkillsResponse getSkills(Long id);

    /** 按提交顺序替换全局绑定。原绑定已变化时拒绝覆盖，空数组清空绑定。 */
    void updateSkills(Long id, AgentSkillUpdateRequest request);

    /** 仅在内存副本应用与保存一致的校验。多租户部署仅平台管理员可预览未保存的全局变更。 */
    AiAgentConfig preview(AiAgentConfig current, AiAgentConfig patch);

    /** 可编辑配置和全局绑定的版本摘要，用于保存前检测并发修改。 */
    String revision(AiAgentConfig config);

    /** 有预览摘要时，在行锁内校验后更新。兼容未传摘要的原配置入口。 */
    void update(Long id, AiAgentConfig config, String expectedRevision);

    /**
     * 更新全局可配置项，多租户部署时仅允许平台管理员修改。
     */
    void update(Long id, AiAgentConfig config);
}
