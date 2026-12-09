package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.config.AiMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工具注册表：Spring Bean 自动收集
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> tools;
    private final AiMetrics aiMetrics;

    /** 测试便捷构造(无指标) */
    public ToolRegistry(List<AgentTool> toolList) {
        this(toolList, null);
    }

    // 双构造器并存时 Spring 无法自动选定,显式标注注入构造器
    @Autowired
    public ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics) {
        this.tools = toolList.stream()
                .collect(Collectors.toUnmodifiableMap(AgentTool::name, Function.identity()));
        this.aiMetrics = aiMetrics;
    }

    /** 固定当前发起人的工具集合，能力说明、模型工具定义与执行路由共同使用这份目录。 */
    public ToolRegistry legacyRun(ToolExecutionContext caller) {
        return new ToolRegistry(conversationTools().stream().filter(tool -> tool.availableToCaller(caller)).toList(), aiMetrics);
    }

    /** 当前可配置的通用工具，业务按次授权的工具不公开在这个目录中。 */
    public List<AgentTool> conversationTools() {
        return registeredConversationTools().stream().filter(AgentTool::availableInConversation).toList();
    }

    /** 管理目录保留通用工具的定义，即使当前部署已停用某个工具。 */
    public List<AgentTool> registeredConversationTools() {
        return tools.values().stream()
                .filter(tool -> tool.definition().scope() == AgentToolDefinition.Scope.CONVERSATION
                        && tool.effect() == Effect.READ)
                .sorted(Comparator.comparing(AgentTool::name)).toList();
    }

    /** 用任务实例提供独立的工具目录，运行期间沿用底座指标。 */
    public ToolRegistry businessRun(List<AgentTool> authorizedTools) {
        return new ToolRegistry(authorizedTools, aiMetrics);
    }

    public AgentTool get(String name) {
        AgentTool tool = tools.get(name);
        if (tool == null) {
            throw new BusinessException("未注册的 Agent 工具: " + name);
        }
        return tool;
    }

    /** 带执行上下文的工具执行（不感知上下文的工具经 default 委托保持原行为），含计时指标 */
    public Object execute(String name, Map<String, Object> args, ToolExecutionContext context) {
        AgentTool tool = get(name);
        if (tool.effect() == Effect.WRITE) {
            throw new BusinessException("业务写工具必须通过审批命令执行");
        }
        if (aiMetrics == null) {
            return invoke(tool, args, context);
        }
        long start = System.currentTimeMillis();
        try {
            Object result = invoke(tool, args, context);
            aiMetrics.toolCall(name, true, System.currentTimeMillis() - start);
            return result;
        } catch (RuntimeException e) {
            aiMetrics.toolCall(name, false, System.currentTimeMillis() - start);
            throw e;
        }
    }

    private static Object invoke(AgentTool tool, Map<String, Object> args, ToolExecutionContext context) {
        if (tool instanceof TypedReadTool<?, ?>.Binding typed) {
            var params = AgentJson.readToolArguments(args, tool.definition().argumentType());
            return typed.read(params, context);
        }
        return tool.execute(args, context);
    }

    /** null 继承当前运行的全部工具，显式空集合禁止调用任何工具。 */
    public List<AgentTool> availableTools(Collection<String> allowed) {
        return tools.values().stream().filter(tool -> isAllowed(tool.name(), allowed))
                .sorted(Comparator.comparing(AgentTool::name)).toList();
    }

    /**
     * 工具清单描述（注入决策节点提示词）
     */
    public String describeTools() {
        return describeTools(null);
    }

    /**
     * 用与原生调用相同的定义生成 JSON 回退提示词。
     */
    public String describeTools(Collection<String> allowed) {
        StringBuilder sb = new StringBuilder();
        for (AgentTool tool : availableTools(allowed)) {
            var definition = tool.definition();
            sb.append("- ").append(definition.code())
                    .append(definition.requiresApproval() ? "（高危，需人工确认）" : "")
                    .append("：").append(definition.description())
                    .append(" 参数 Schema：").append(AgentJson.write(AgentJson.toolSchema(definition))).append('\n');
        }
        return sb.toString();
    }

    /**
     * 工具是否在白名单内（null 继承本次工具，空集合禁用）
     */
    public boolean isAllowed(String name, Collection<String> allowed) {
        return tools.containsKey(name) && (allowed == null || allowed.contains(name));
    }

    public boolean hasHighRisk(Collection<String> toolNames) {
        return toolNames.stream().map(tools::get).anyMatch(t -> t != null && t.highRisk());
    }
}
