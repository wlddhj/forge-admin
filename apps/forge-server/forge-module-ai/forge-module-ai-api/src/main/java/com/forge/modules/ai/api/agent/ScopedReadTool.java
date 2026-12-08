package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** 当前业务资源上的无参查询。每个实例限一次取证，拒绝额外参数或运行范围变化。 */
public final class ScopedReadTool implements AgentTool {
    private final String name;
    private final String description;
    private final ToolExecutionContext scope;
    private final Supplier<AgentToolOutput> query;
    private final AtomicBoolean used = new AtomicBoolean();

    public ScopedReadTool(String name, String description, ToolExecutionContext scope, Supplier<AgentToolOutput> query) {
        this.name = name;
        this.description = description;
        this.scope = scope;
        this.query = query;
    }

    @Override public String name() { return name; }
    @Override public String description() { return description; }
    @Override public Map<String, String> parameterSpec() { return Map.of(); }
    @Override public Effect effect() { return Effect.READ; }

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
