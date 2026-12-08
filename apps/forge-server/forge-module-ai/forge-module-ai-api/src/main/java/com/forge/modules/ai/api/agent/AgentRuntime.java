package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;

import java.util.function.Consumer;

/** 业务 Agent 的统一 Java 入口，运行和步骤由 AI 模块记录。 */
@FunctionalInterface
public interface AgentRuntime {

    /**
     * 按已注册的代码定义运行，结果结构和业务完成条件在记录成功或生成审批待办前校验。
     * 仅实现既有请求入口的适配器可继续作为函数式接口使用。
     */
    default <I, R> AgentOutcome<R> run(AgentDefinition<I, R> definition,
                                       ToolExecutionContext scope, I input) {
        throw new UnsupportedOperationException("当前实现未注册声明式业务 Agent");
    }

    /** 同步完成本次已授权的业务运行。事件订阅者可为空，应快速返回且支持工具线程调用。 */
    AgentRunResult run(AgentRunRequest request, Consumer<AgentRunEvent> observer);

    /** 同步运行并收集结果。 */
    default AgentRunResult run(AgentRunRequest request) {
        return run(request, null);
    }
}
