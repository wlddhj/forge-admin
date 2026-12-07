package com.forge.modules.ai.api.agent;

import java.util.function.Consumer;

/** 业务 Agent 的统一 Java 入口，运行和步骤由 AI 模块记录。 */
public interface AgentRuntime {

    /** 同步完成本次已授权的业务运行。事件订阅者可为空，应快速返回且支持工具线程调用。 */
    AgentRunResult run(AgentRunRequest request, Consumer<AgentRunEvent> observer);

    /** 同步运行并收集结果。 */
    default AgentRunResult run(AgentRunRequest request) {
        return run(request, null);
    }
}
