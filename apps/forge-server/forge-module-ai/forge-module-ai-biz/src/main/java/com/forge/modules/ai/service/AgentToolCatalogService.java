package com.forge.modules.ai.service;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.dto.response.AgentToolsResponse.AgentReference;
import com.forge.modules.ai.dto.response.AgentToolsResponse.Source;
import com.forge.modules.ai.dto.response.AgentToolsResponse.ToolItem;
import com.forge.modules.ai.dto.response.AgentToolsResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 汇总通用注册工具和业务静态定义。目录仅提供元数据，运行仍由资源授权和工具策略决定。 */
@Service
public class AgentToolCatalogService {

    private final ToolRegistry registry;
    private final AgentCatalog agents;
    private final AiAgentConfigService configs;
    private final ObjectMapper json;
    private final Map<String, AgentToolDefinition> definitions;

    public AgentToolCatalogService(ToolRegistry registry, AgentCatalog agents, AiAgentConfigService configs, ObjectMapper json) {
        this.registry = registry;
        this.agents = agents;
        this.configs = configs;
        this.json = json;
        var declared = new LinkedHashMap<String, AgentToolDefinition>();
        registry.registeredConversationTools().forEach(tool -> register(declared, tool.definition()));
        agents.definitions().forEach(agent -> agent.spec().tools().forEach(tool -> register(declared, tool)));
        this.definitions = Map.copyOf(declared);
    }

    /** 返回完整工具目录及关联 Agent。停用的通用工具也保留在目录中。 */
    public List<ToolItem> list() {
        var callers = new LinkedHashMap<String, List<AgentReference>>();
        for (AiAgentConfig config : configs.listAll()) {
            var reference = new AgentReference(config.getAgentCode(), config.getAgentName(), enabled(config));
            for (String code : codes(config, source(config))) {
                callers.computeIfAbsent(code, key -> new ArrayList<>()).add(reference);
            }
        }
        var conversation = availableConversationCodes();
        return definitions.values().stream().sorted(Comparator.comparing(AgentToolDefinition::code))
                .map(tool -> item(tool, conversation, callers.getOrDefault(tool.code(), List.of()))).toList();
    }

    /** 按 Agent 配置返回来源、启停状态和工具范围。 */
    public AgentToolsResponse get(Long id) {
        var config = configs.getById(id);
        if (config == null) {
            throw new BusinessException(404, "Agent 配置不存在");
        }
        Source source = source(config);
        var conversation = availableConversationCodes();
        var tools = codes(config, source).stream().map(definitions::get)
                .map(tool -> item(tool, conversation, List.of())).toList();
        return new AgentToolsResponse(config.getAgentCode(), config.getAgentName(), enabled(config), source, tools,
                source == Source.BUSINESS_CONFIG ? AgentBusinessSettings.from(config, json).tools().stream().sorted().toList()
                        : List.of());
    }

    private Set<String> availableConversationCodes() {
        var scope = ToolExecutionContext.of(UserContext.getCurrentUserId(), TenantContextHolder.getTenantId());
        return registry.assistantRun(scope).availableTools(null).stream().map(AgentTool::name).collect(Collectors.toSet());
    }

    private Source source(AiAgentConfig config) {
        if (AiAgentConfig.MODE_LEGACY.equals(config.getExecutionMode())) {
            return Source.CONVERSATION;
        }
        return agents.find(config.getAgentCode()) == null ? Source.BUSINESS_CONFIG : Source.BUSINESS_DEFINITION;
    }

    private List<String> codes(AiAgentConfig config, Source source) {
        return switch (source) {
            case CONVERSATION -> (ConversationalAssistantGraph.isBuiltInAssistant(config)
                    ? registry.registeredConversationTools() : registry.registeredLegacyTools()).stream().map(AgentTool::name).toList();
            case BUSINESS_DEFINITION -> agents.find(config.getAgentCode()).spec().toolCodes().stream().sorted().toList();
            // 兼容配置白名单仅是授权上限，无法预知业务调用方将绑定的工具定义。
            case BUSINESS_CONFIG -> List.of();
        };
    }

    private static ToolItem item(AgentToolDefinition tool, Set<String> conversation, List<AgentReference> callers) {
        var display = tool.argumentType() == null ? tool : new AgentToolDefinition(tool.code(), tool.title(), tool.module(),
                tool.scope(), tool.effect(), tool.requiresApproval(), tool.description(), AgentJson.toolSchema(tool));
        return new ToolItem(display, tool.scope() == AgentToolDefinition.Scope.BUSINESS || conversation.contains(tool.code()),
                List.copyOf(callers));
    }

    private static boolean enabled(AiAgentConfig config) {
        return Integer.valueOf(1).equals(config.getStatus());
    }

    private static void register(Map<String, AgentToolDefinition> definitions, AgentToolDefinition tool) {
        var existing = definitions.putIfAbsent(tool.code(), tool);
        if (existing != null && !existing.equals(tool)) {
            throw new IllegalArgumentException("重复的 Agent 工具编码 " + tool.code());
        }
    }
}
