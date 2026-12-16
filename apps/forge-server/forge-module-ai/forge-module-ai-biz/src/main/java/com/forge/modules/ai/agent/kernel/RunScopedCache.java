package com.forge.modules.ai.agent.kernel;

import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AiModelResolver;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * run 级配置缓存：Agent/模型配置在一次运行内不变，图节点循环内重复查库改为首次加载后复用
 * （computeIfAbsent 天然去重并发首查）。生命周期 = 单次 AgentGraphRunner.execute。
 */
@Slf4j
public class RunScopedCache {

    private final AiAgentConfigMapper agentConfigMapper;
    private final AiModelConfigMapper modelConfigMapper;
    private final AiModelResolver resolver;

    private final Map<Long, AiAgentConfig> agents = new ConcurrentHashMap<>();
    private final Map<Long, AiModelConfig> models = new ConcurrentHashMap<>();
    private final Map<String, AiModelConfig> modelsByType = new ConcurrentHashMap<>();

    public RunScopedCache(AiAgentConfigMapper agentConfigMapper, AiModelConfigMapper modelConfigMapper, AiModelResolver resolver) {
        this.resolver = resolver;
        this.agentConfigMapper = agentConfigMapper;
        this.modelConfigMapper = modelConfigMapper;
    }

    public AiAgentConfig agent(Long id) {
        if (id == null) {
            return null;
        }
        return agents.computeIfAbsent(id, agentConfigMapper::selectById);
    }

    public AiModelConfig model(Long id) {
        if (id == null) {
            return null;
        }
        return models.computeIfAbsent(id, key -> {
            AiModelConfig config = modelConfigMapper.selectById(key);
            return config != null && Integer.valueOf(1).equals(config.getStatus())
                    && AiModelTypes.supportsChat(config.getModelType()) ? config : null;
        });
    }

    /** 在本次运行中复用同类型的默认模型解析结果。 */
    public AiModelConfig modelByType(String modelType) {
        if (!AiModelTypes.supportsChat(modelType)) {
            return null;
        }
        return modelsByType.computeIfAbsent(modelType, resolver::resolveDefault);
    }

    /** 本轮实际解析的模型、绑定来源和快速模式。模型映射允许业务阶段进一步收紧单次输出。 */
    public record NodeModels(Map<String, AiModelConfig> models, Map<String, String> bindings, Set<String> fastNodes) {}

    /**
     * 正式运行与只读预览共享节点解析、默认选择与快速模式，未解析的可选节点沿用图内降级规则。
     * 解析 model_bindings：{"节点":{"modelId":1}|{"modelType":"text"}}（经 run 级缓存取模型）
     */
    public NodeModels resolveNodeModels(AiAgentConfig agentConfig, ObjectMapper objectMapper,
                                        boolean preferFastResponse, boolean assistantChat) {
        Map<String, AiModelConfig> nodeModels = new HashMap<>();
        Map<String, String> origins = new HashMap<>();
        Set<String> fast = new HashSet<>();
        if (agentConfig.getModelBindings() == null || agentConfig.getModelBindings().isBlank()) {
            return new NodeModels(nodeModels, origins, fast);
        }
        try {
            JsonNode bindings = objectMapper.readTree(agentConfig.getModelBindings());
            bindings.properties().forEach(entry -> {
                String node = entry.getKey();
                JsonNode binding = entry.getValue();
                AiModelConfig model = null;
                if (binding.has("modelId")) {
                    model = model(binding.get("modelId").asLong());
                } else if (binding.has("modelType")) {
                    model = modelByType(binding.get("modelType").asText());
                }
                if (model != null) {
                    boolean fastDecision = assistantChat && ConversationalAssistantGraph.NODE_DECISION.equals(node)
                            && binding.path("fastResponse").asBoolean(true);
                    if (fastDecision) {
                        // 总结节点缺省时原本继承决策模型，保留其原始设置，仅决策节点使用快速模式。
                        nodeModels.putIfAbsent(ConversationalAssistantGraph.NODE_SUMMARY, model);
                        origins.putIfAbsent(ConversationalAssistantGraph.NODE_SUMMARY, "DECISION");
                    }
                    boolean quick = preferFastResponse || fastDecision;
                    nodeModels.put(node, quick ? resolver.forFastResponse(model) : model);
                    origins.put(node, binding.has("modelId") ? "ID" : "DEFAULT");
                    if (quick) fast.add(node);
                }
            });
        } catch (Exception e) {
            log.warn("Agent 模型绑定解析失败，配置编号 {}，错误类型 {}", agentConfig.getId(), e.getClass().getSimpleName());
        }
        return new NodeModels(nodeModels, origins, fast);
    }
}
