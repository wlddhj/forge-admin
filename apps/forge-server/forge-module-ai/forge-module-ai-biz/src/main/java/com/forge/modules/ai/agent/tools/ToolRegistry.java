package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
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
                .collect(Collectors.toMap(AgentTool::name, Function.identity()));
        this.aiMetrics = aiMetrics;
    }

    /** 保留旧对话、团队、定时和恢复入口原有的通用工具集合。 */
    public ToolRegistry legacyRun() {
        return legacyRun(ToolExecutionContext.UNRESTRICTED);
    }

    /** 固定当前发起人的工具集合，能力说明、模型工具定义与执行路由共同使用这份目录。 */
    public ToolRegistry legacyRun(ToolExecutionContext caller) {
        return new ToolRegistry(conversationTools().stream().filter(tool -> tool.availableToCaller(caller)).toList(), aiMetrics);
    }

    /** 当前可配置的通用工具，业务按次授权的工具不公开在这个目录中。 */
    public List<AgentTool> conversationTools() {
        return tools.values().stream().filter(AgentTool::availableInConversation)
                .filter(tool -> tool.effect() != AgentTool.Effect.WRITE)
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
        if (tool.effect() == AgentTool.Effect.WRITE) {
            throw new BusinessException("业务写工具必须通过审批命令执行");
        }
        if (aiMetrics == null) {
            return tool.execute(args, context);
        }
        long start = System.currentTimeMillis();
        try {
            Object result = tool.execute(args, context);
            aiMetrics.toolCall(name, true, System.currentTimeMillis() - start);
            return result;
        } catch (RuntimeException e) {
            aiMetrics.toolCall(name, false, System.currentTimeMillis() - start);
            throw e;
        }
    }

    /** 全部注册工具（原生 tool-callback 构建用） */
    public Collection<AgentTool> all() {
        return tools.values();
    }

    /**
     * 工具清单描述（注入决策节点提示词）
     */
    public String describeTools() {
        return describeTools(null);
    }

    /**
     * 工具清单描述（按白名单过滤；null/空集合 = 全部工具）
     */
    public String describeTools(java.util.Collection<String> allowed) {
        StringBuilder sb = new StringBuilder();
        for (AgentTool tool : tools.values()) {
            if (allowed != null && !allowed.isEmpty() && !allowed.contains(tool.name())) {
                continue;
            }
            sb.append("- ").append(tool.name())
                    .append(tool.highRisk() ? "（高危，需人工确认）" : "")
                    .append(": ").append(tool.description());
            if (!tool.parameterSpec().isEmpty()) {
                sb.append(" 参数: ");
                tool.parameterSpec().forEach((k, v) -> sb.append(k).append("=").append(v).append("; "));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /**
     * 工具是否在白名单内（null/空白名单 = 允许全部）
     */
    public boolean isAllowed(String name, java.util.Collection<String> allowed) {
        return tools.containsKey(name) && (allowed == null || allowed.isEmpty() || allowed.contains(name));
    }

    public boolean hasHighRisk(java.util.Collection<String> toolNames) {
        return toolNames.stream().map(tools::get).anyMatch(t -> t != null && t.highRisk());
    }
}
