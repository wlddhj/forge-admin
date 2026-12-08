package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** 当前业务资源上的无参查询。每个实例限一次取证，拒绝额外参数或运行范围变化。 */
public final class ScopedReadTool implements AgentTool {
    private final AgentToolDefinition definition;
    private final ToolExecutionContext scope;
    private final Supplier<AgentToolOutput> query;
    private final AtomicBoolean used = new AtomicBoolean();

    /** 将无参的业务查询定义绑定到一次已授权运行。 */
    public ScopedReadTool(AgentToolDefinition definition, ToolExecutionContext scope, Supplier<AgentToolOutput> query) {
        if (definition.scope() != AgentToolDefinition.Scope.BUSINESS || definition.effect() != Effect.READ
                || definition.requiresApproval() || !definition.inputSchema().equals(AgentToolDefinition.objectSchema(Map.of()))) {
            throw new IllegalArgumentException("仅支持无参的业务只读查询");
        }
        this.definition = definition;
        this.scope = scope;
        this.query = query;
    }

    @Override public AgentToolDefinition definition() { return definition; }

    @Override public Object execute(Map<String, Object> args) {
        throw new IllegalArgumentException("业务查询必须绑定运行范围");
    }

    @Override public AgentToolOutput execute(Map<String, Object> args, ToolExecutionContext actual) {
        if (!scope.equals(actual) || !args.isEmpty() || !used.compareAndSet(false, true)) {
            throw new IllegalArgumentException("工具调用超出授权范围");
        }
        return query.get();
    }
}
