package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 业务模块的定义目录。首次注册只补缺失行，多节点启动依赖 agent_code 唯一键仲裁。 */
@Component
public class AgentCatalog implements ApplicationRunner {
    private final Map<String, AgentDefinition<?, ?>> definitions = new HashMap<>();
    private final AiAgentConfigMapper configs;
    private final ObjectMapper json;

    public AgentCatalog(List<AgentDefinition<?, ?>> beans, AiAgentConfigMapper configs, ObjectMapper json) {
        this.configs = configs;
        this.json = json;
        for (var definition : beans) {
            String code = definition.spec().code();
            if (definitions.putIfAbsent(code, definition) != null) {
                throw new IllegalArgumentException("重复的业务 Agent 编码 " + code);
            }
            if (definition instanceof ApprovedAgent<?, ?, ?> writer && writer.commandVersion() < 1) {
                throw new IllegalArgumentException("命令版本必须为正数 " + code);
            }
        }
    }

    /** 查找实际部署的业务能力，也用于从持久化命令恢复。 */
    public AgentDefinition<?, ?> find(String code) { return definitions.get(code); }

    /** 返回已部署的业务定义，供管理端读取其静态能力。 */
    public List<AgentDefinition<?, ?>> definitions() { return List.copyOf(definitions.values()); }

    @Override
    public void run(ApplicationArguments args) {
        for (var definition : definitions.values()) {
            var spec = definition.spec();
            var query = new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getAgentCode, spec.code());
            AiAgentConfig config = configs.selectOne(query);
            if (config == null) {
                config = new AiAgentConfig();
                config.setAgentCode(spec.code());
                config.setAgentName(spec.name());
                config.setExecutionMode(AiAgentConfig.MODE_BUSINESS);
                config.setGraphKey("conversational-assistant");
                config.setSystemPrompt(spec.prompt());
                config.setAllowedSources(json.writeValueAsString(List.of(spec.source())));
                config.setAllowedTools(json.writeValueAsString(spec.toolCodes()));
                config.setModelBindings("{\"decision\":{\"modelType\":\"text\"}}");
                config.setMaxSteps(spec.maxSteps());
                config.setToolsPerStep(spec.toolsPerStep());
                config.setTimeoutSeconds(spec.timeoutSeconds());
                config.setStatus(1);
                try {
                    configs.insert(config);
                } catch (DuplicateKeyException collision) {
                    config = configs.selectOne(query);
                    if (config == null) { throw collision; }
                }
            }
            if (!AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())) {
                throw new BusinessException("业务 Agent 编码与已有配置冲突 " + spec.code());
            }
            // 来源和工具随部署的能力更新。仅更新这两列，保留管理员同时修改的模型、提示词和预算。
            var stored = AgentBusinessSettings.from(config, json);
            if (!stored.sources().equals(Set.of(spec.source())) || !stored.tools().equals(spec.toolCodes())) {
                configs.update(null, new LambdaUpdateWrapper<AiAgentConfig>()
                        .eq(AiAgentConfig::getId, config.getId())
                        .set(AiAgentConfig::getAllowedSources, json.writeValueAsString(List.of(spec.source())))
                        .set(AiAgentConfig::getAllowedTools, json.writeValueAsString(spec.toolCodes())));
            }
        }
    }
}
