package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.config.AiMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工具注册表：Spring Bean 自动收集
 */
@Component
@Slf4j
public class ToolRegistry {

    private final Map<String, AgentTool> tools;
    private final AiMetrics aiMetrics;
    private final AssistantToolAccess assistantAccess;
    private final ToolExecutionContext assistantCaller;

    /** 测试便捷构造(无指标) */
    public ToolRegistry(List<AgentTool> toolList) {
        this(toolList, null);
    }

    public ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics) {
        this(toolList, aiMetrics, null);
    }

    @Autowired
    ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics, AssistantToolAccess assistantAccess) {
        this(toolList, aiMetrics, assistantAccess, null);
    }

    private ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics, AssistantToolAccess assistantAccess,
                         ToolExecutionContext assistantCaller) {
        this.tools = toolList.stream()
                .collect(Collectors.toUnmodifiableMap(AgentTool::name, Function.identity()));
        this.aiMetrics = aiMetrics;
        this.assistantAccess = assistantAccess;
        this.assistantCaller = assistantCaller;
    }

    /** 固定当前发起人的工具集合，能力说明、模型工具定义与执行路由共同使用这份目录。 */
    public ToolRegistry legacyRun(ToolExecutionContext caller) {
        return new ToolRegistry(conversationTools().stream().filter(tool -> tool.availableToCaller(caller)).toList(), aiMetrics);
    }

    /** 通用助手绑定本轮身份，并用该身份一次性筛选有权调用的专用工具。 */
    public ToolRegistry assistantRun(ToolExecutionContext caller) {
        var active = new ArrayList<>(legacyRun(ToolExecutionContext.of(caller.userId())).tools.values());
        var candidates = registeredConversationTools().stream()
                .filter(AgentTool::availableInConversation)
                .filter(AssistantReadTool.class::isInstance).map(AssistantReadTool.class::cast).toList();
        if (assistantAccess != null && !candidates.isEmpty()) {
            try {
                active.addAll(assistantAccess.asCaller(caller,
                        () -> candidates.stream().filter(AssistantReadTool::allowed).toList()));
            } catch (BusinessException denied) {
                if (!Integer.valueOf(403).equals(denied.getCode())) {
                    throw denied;
                }
            }
        }
        return new ToolRegistry(active, aiMetrics, assistantAccess, caller);
    }

    /** 当前可配置的通用工具，业务按次授权的工具不公开在这个目录中。 */
    public List<AgentTool> conversationTools() {
        return registeredLegacyTools().stream().filter(AgentTool::availableInConversation).toList();
    }

    /** 团队及其他对话配置仅继承原有通用工具，包含尚处于停用状态的合法编码。 */
    public List<AgentTool> registeredLegacyTools() {
        return registeredConversationTools().stream().filter(tool -> !(tool instanceof AssistantReadTool)).toList();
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

    private Object invoke(AgentTool tool, Map<String, Object> args, ToolExecutionContext context) {
        if (tool instanceof AssistantReadTool assistantTool) {
            return readAsAssistant(assistantTool, args, context);
        }
        if (tool instanceof TypedReadTool<?, ?>.Binding typed) {
            var params = AgentJson.readToolArguments(args, tool.definition().argumentType());
            return typed.read(params, context);
        }
        return tool.execute(args, context);
    }

    private Object readAsAssistant(AssistantReadTool tool, Map<String, Object> args, ToolExecutionContext context) {
        if (assistantCaller == null || context == null || !Objects.equals(assistantCaller.userId(), context.userId())) {
            throw new BusinessException(403, "此工具只能在已授权的通用助手中执行");
        }
        if (!args.isEmpty()) {
            throw new BusinessException(400, "此工具不接受参数");
        }
        try {
            return assistantAccess.asCaller(assistantCaller, () -> {
                if (!tool.allowed()) {
                    throw new BusinessException(403, "没有权限查询这项业务数据");
                }
                return tool.read();
            });
        } catch (RuntimeException failure) {
            if (failure instanceof BusinessException denied && Integer.valueOf(403).equals(denied.getCode())) {
                throw new BusinessException(403, "没有权限查询这项业务数据");
            }
            // 查询内部异常只记服务端日志，图内只返回可展示的信息。
            log.warn("助手只读工具查询失败 tool={}", tool.name(), failure);
            throw new BusinessException("暂时无法查询这项业务数据");
        }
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
