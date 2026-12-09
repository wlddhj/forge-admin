package com.forge.modules.ai.api.agent.task;

/** 任务阶段失败。消息会显示给发起人，只能使用安全文案，runId 可为空。 */
public final class AgentTaskFailure extends RuntimeException {
    private final Long runId;

    public AgentTaskFailure(String message, Long runId) {
        super(message);
        this.runId = runId;
    }

    /** 用于联系单次 Agent 运行的编号。 */
    public Long runId() { return runId; }
}
