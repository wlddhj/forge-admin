package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** 类型化业务只读工具。参数 record 同时用于模型 Schema 和服务端反序列化，领域约束可在构造器中校验。 */
public final class TypedReadTool<P extends Record, V> {
    private final AgentToolDefinition definition;
    private final Class<P> argumentType;
    private final Class<V> evidenceType;

    /** 声明带参数的只读工具及其证据类型。实例始终绑定到一次已授权的业务运行。 */
    public TypedReadTool(String code, String title, String module, String description, Class<P> argumentType, Class<V> evidenceType) {
        this.argumentType = Objects.requireNonNull(argumentType);
        this.evidenceType = Objects.requireNonNull(evidenceType);
        definition = new AgentToolDefinition(code, title, module, AgentToolDefinition.Scope.BUSINESS,
                AgentToolDefinition.Effect.READ, false, description, Map.of(), argumentType);
    }

    /** 返回放入 Agent 声明的工具元数据。 */
    public AgentToolDefinition definition() { return definition; }

    /** 在指定资源上绑定最多一次的只读取证，参数校验失败不消耗调用额度。 */
    public AgentTool bindOnce(ToolExecutionContext scope, Function<P, Output<V>> query) {
        return new Binding(scope, query);
    }

    /** 只转换属于此工具的本次已完成证据，遇到其他工具返回空值。 */
    public V evidence(ToolObservation observation) {
        return definition.code().equals(observation.toolName()) ? evidenceType.cast(observation.value()) : null;
    }

    /** 不接受参数的工具使用空对象。 */
    public record NoArguments() {}

    /** 模型可见投影、只在 Java 中传递的证据及历史可展示的简短摘要。 */
    public record Output<V>(Object modelData, V evidence, String summary) {}

    /** 由底座先转换参数再执行。业务接入只使用定义和 bindOnce。 */
    public final class Binding implements AgentTool {
        private final ToolExecutionContext scope;
        private final Function<P, Output<V>> query;
        private final AtomicBoolean used = new AtomicBoolean();

        private Binding(ToolExecutionContext scope, Function<P, Output<V>> query) {
            this.scope = Objects.requireNonNull(scope);
            this.query = Objects.requireNonNull(query);
        }

        @Override public AgentToolDefinition definition() { return definition; }

        @Override
        public Object execute(Map<String, Object> args) {
            throw new IllegalArgumentException("类型化工具须由已授权的 Agent 运行调用");
        }

        /** 仅允许绑定时的身份和资源。错误参数在执行函数之前被拒绝。 */
        public AgentToolOutput read(Record params, ToolExecutionContext actual) {
            P typed = argumentType.cast(Objects.requireNonNull(params));
            if (!scope.equals(actual) || !used.compareAndSet(false, true)) {
                throw new IllegalArgumentException("工具调用超出授权范围");
            }
            var result = query.apply(typed);
            return new AgentToolOutput(result.modelData(), result.evidence(), result.summary());
        }
    }
}
