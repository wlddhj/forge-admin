package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.response.AgentSkillsResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.service.AiAgentConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/** 管理全局共享的 Agent 配置及对话可用的配置目录。 */
@Service
@RequiredArgsConstructor
public class AiAgentConfigServiceImpl implements AiAgentConfigService {

    private final AiAgentConfigMapper agentConfigMapper;
    private final ObjectMapper objectMapper;
    private final TenantProperties tenantProperties;
    private final AgentCatalog catalog;
    private final AgentSkillCatalog skills;

    @Override
    public List<AiAgentConfig> listEnabled() {
        return agentConfigMapper.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getStatus, 1)
                .eq(AiAgentConfig::getExecutionMode, AiAgentConfig.MODE_LEGACY)
                .orderByAsc(AiAgentConfig::getId));
    }

    @Override
    public List<AiAgentConfig> listAll() {
        return agentConfigMapper.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                .orderByAsc(AiAgentConfig::getId));
    }

    @Override
    public AiAgentConfig getById(Long id) {
        return agentConfigMapper.selectById(id);
    }

    /** 配置影响所有租户，单租户部署沿用管理接口已有的编辑权限。 */
    private void requireGlobalEditor() {
        UserContext user = UserContext.get();
        if (Boolean.TRUE.equals(tenantProperties.getEnable()) && (user == null || !user.isPlatformAdmin())) {
            throw new BusinessException(403, "仅平台管理员可修改全局 Agent 配置");
        }
    }

    @Override
    public AgentSkillsResponse getSkills(Long id) {
        requireGlobalEditor();
        var config = agentConfigMapper.selectById(id);
        if (config == null) throw new BusinessException(404, "Agent 配置不存在");
        // 仅有绑定权限时可以选择平台版本，但不可借此读取平台正文。
        var authentication = SecurityHelper.getAuthentication();
        boolean showContent = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(auth -> "ai:skill:query".equals(auth.getAuthority()));
        return skills.describe(config, showContent);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateSkills(Long id, AgentSkillUpdateRequest request) {
        requireGlobalEditor();
        skills.validateForBinding(request.bindings());
        // 锁内比较打开抽屉时的有序引用，避免两个管理员基于同一旧值互相覆盖。
        var config = agentConfigMapper.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getId, id).last("FOR UPDATE"));
        if (config == null) throw new BusinessException(404, "Agent 配置不存在");
        var current = AgentSkillCatalog.bindings(config);
        if (!current.equals(request.expected())) {
            throw new BusinessException(409, "技能绑定已变化，请重新加载后再保存");
        }
        if (current.equals(request.bindings())) return;
        agentConfigMapper.update(null, new LambdaUpdateWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getId, id)
                .set(AiAgentConfig::getSkillBindings, objectMapper.writeValueAsString(request.bindings()))
                .set(AiAgentConfig::getUpdateBy, UserContext.getCurrentUserId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, AiAgentConfig config) {
        requireGlobalEditor();
        AiAgentConfig existing = agentConfigMapper.selectById(id);
        if (existing == null) {
            throw new BusinessException("Agent 配置不存在");
        }
        if (config.getAgentName() != null) {
            existing.setAgentName(config.getAgentName());
        }
        if (config.getDescription() != null) {
            existing.setDescription(config.getDescription());
        }
        if (config.getSystemPrompt() != null) {
            existing.setSystemPrompt(config.getSystemPrompt());
        }
        if (config.getUserPromptTemplate() != null) {
            existing.setUserPromptTemplate(config.getUserPromptTemplate());
        }
        if (config.getModelBindings() != null) {
            existing.setModelBindings(config.getModelBindings());
        }
        if (config.getMaxSteps() != null) {
            if (config.getMaxSteps() < 1 || config.getMaxSteps() > 50) {
                throw new BusinessException("最大步数须在 1-50 之间");
            }
            existing.setMaxSteps(config.getMaxSteps());
        }
        if (config.getStatus() != null) {
            existing.setStatus(config.getStatus());
        }
        if (config.getRemark() != null) {
            existing.setRemark(config.getRemark());
        }
        var definition = catalog.find(existing.getAgentCode());
        if (definition != null) {
            var limits = definition.spec();
            if (config.getAllowedSources() != null || config.getAllowedTools() != null) {
                throw new BusinessException("业务来源与工具由代码定义");
            }
            if (config.getToolsPerStep() != null && config.getToolsPerStep() > limits.toolsPerStep()
                    || config.getTimeoutSeconds() != null && config.getTimeoutSeconds() > limits.timeoutSeconds()
                    || config.getMaxSteps() != null && config.getMaxSteps() > limits.maxSteps()) {
                throw new BusinessException("超出业务定义预算：最多 " + limits.maxSteps() + " 轮，每轮 "
                        + limits.toolsPerStep() + " 个工具，总时限 " + limits.timeoutSeconds() + " 秒");
            }
            if (config.getModelBindings() != null) {
                JsonNode bindings;
                try {
                    bindings = objectMapper.readTree(config.getModelBindings());
                } catch (RuntimeException malformed) {
                    throw new BusinessException("模型绑定须为合法的 JSON 对象");
                }
                var decision = bindings == null ? null : bindings.path("decision");
                if (decision == null || !decision.isObject()
                        || !(decision.path("modelId").asLong(0L) > 0 || "text".equals(decision.path("modelType").asText("")))) {
                    throw new BusinessException("业务 Agent 需要有效的决策模型绑定");
                }
            }
        }
        applyBusinessSettings(existing, config);
        agentConfigMapper.updateById(existing);
    }

    /** 部分更新沿用未传字段。共享校验保证运行入口能安全读取写入后的配置。 */
    private void applyBusinessSettings(AiAgentConfig existing, AiAgentConfig update) {
        if (update.getAllowedSources() == null && update.getAllowedTools() == null
                && update.getToolsPerStep() == null && update.getTimeoutSeconds() == null) {
            return;
        }
        if (!AiAgentConfig.MODE_BUSINESS.equals(existing.getExecutionMode())) {
            throw new BusinessException("仅业务 Agent 可设置调用来源、工具范围和业务预算");
        }
        if (update.getAllowedSources() != null) {
            existing.setAllowedSources(update.getAllowedSources());
        }
        if (update.getAllowedTools() != null) {
            existing.setAllowedTools(update.getAllowedTools());
        }
        if (update.getToolsPerStep() != null) {
            existing.setToolsPerStep(update.getToolsPerStep());
        }
        if (update.getTimeoutSeconds() != null) {
            existing.setTimeoutSeconds(update.getTimeoutSeconds());
        }
        AgentBusinessSettings.from(existing, objectMapper);
    }
}
