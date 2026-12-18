package com.forge.modules.ai.service;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolApprovals;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Candidate;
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
                .map(tool -> item(tool, tool.scope() == AgentToolDefinition.Scope.BUSINESS || conversation.contains(tool.code()),
                        callers.getOrDefault(tool.code(), List.of()), null)).toList();
    }

    /** 按 Agent 配置返回来源、启停状态和工具范围。 */
    public AgentToolsResponse get(Long id) {
        var config = configs.getById(id);
        if (config == null) {
            throw new BusinessException(404, "Agent 配置不存在");
        }
        Source source = source(config);
        Long tenant = registry.selectedTenant();
        var declared = declared(config, source);
        // 目录保留停用项方便排查，但可用标记必须与租户白名单和当前人的知识授权一致。
        Set<String> available;
        var approvals = new LinkedHashMap<String, String>();
        if (source == Source.CONVERSATION && tenant != null) {
            var caller = ToolExecutionContext.of(UserContext.getCurrentUserId(), TenantContextHolder.getTenantId());
            var entry = interactive(config, source)
                    ? registry.interactiveRun(caller, ConversationalAssistantGraph.isBuiltInAssistant(config))
                    : registry.legacyRun(caller);
            var active = entry.forAgent(id, null, caller);
            var visible = active.availableTools(null);
            visible.forEach(tool -> approvals.put(tool.name(), active.approvalMode(tool)));
            // 普通目录查询不能暴露其他仓库。完整外部候选只在具有工具管理权限的白名单接口展示。
            visible.stream().filter(tool -> tool instanceof McpAgentTool).map(AgentTool::definition).forEach(declared::add);
            available = visible.stream().map(AgentTool::name).collect(Collectors.toSet());
        } else {
            var policy = tenant == null ? List.<String>of() : registry.tenantCodes(tenant, id);
            available = candidates(config).stream().map(Candidate::code)
                    .filter(code -> policy == null || policy.contains(code)).collect(Collectors.toSet());
        }
        var tools = declared.stream()
                .map(tool -> item(tool, available.contains(tool.code()), List.of(), approvals.get(tool.code()))).toList();
        return new AgentToolsResponse(config.getAgentCode(), config.getAgentName(), enabled(config), source, tools,
                source == Source.BUSINESS_CONFIG ? available.stream().sorted().toList() : List.of());
    }

    /** 租户只能从入口已经声明的编码中选择。兼容业务工具没有静态实现，不接受模型或前端自报风险。 */
    public List<Candidate> candidates(AiAgentConfig config) {
        var source = source(config);
        if (source == Source.BUSINESS_CONFIG) {
            return AgentBusinessSettings.from(config, json).tools().stream().sorted()
                    .map(code -> new Candidate(code, code, AgentToolDefinition.Risk.RESTRICTED, false,
                            List.of(ToolApprovals.NONE))).toList();
        }
        var candidates = new ArrayList<>(declared(config, source).stream().map(ToolApprovals::candidate).toList());
        if (interactive(config, source)) candidates.addAll(registry.mcpCandidates());
        return List.copyOf(candidates);
    }

    private static boolean interactive(AiAgentConfig config, Source source) {
        return source == Source.CONVERSATION && ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey());
    }

    /** 仅复制本地声明。平台全局列表不跨租户展示外部服务。 */
    private List<AgentToolDefinition> declared(AiAgentConfig config, Source source) {
        var result = new ArrayList<AgentToolDefinition>();
        codes(config, source).forEach(code -> result.add(definitions.get(code)));
        return result;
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

    private static ToolItem item(AgentToolDefinition tool, boolean available, List<AgentReference> callers, String approvalMode) {
        var display = tool.argumentType() == null ? tool : new AgentToolDefinition(tool.code(), tool.title(), tool.module(),
                tool.scope(), tool.effect(), tool.requiresApproval(), tool.description(), AgentJson.toolSchema(tool));
        return new ToolItem(display, available, List.copyOf(callers), approvalMode);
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
