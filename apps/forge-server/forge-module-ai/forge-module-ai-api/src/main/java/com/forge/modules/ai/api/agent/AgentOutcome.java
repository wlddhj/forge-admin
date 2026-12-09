package com.forge.modules.ai.api.agent;

import java.util.List;

/** 类型化业务结果。等待审批时 value 为已校验的提议，runId 可用于查询后续执行状态。 */
public record AgentOutcome<R>(Long runId, Status status, R value, List<AgentRunResult.ToolObservation> observations,
                              String failureReason, AgentFailureCode failureCode) {
    /** 保留没有失败说明的运行结果构造方式。 */
    public AgentOutcome(Long runId, Status status, R value, List<AgentRunResult.ToolObservation> observations) {
        this(runId, status, value, observations, null, null);
    }

    public AgentOutcome {
        observations = List.copyOf(observations);
    }

    /** INVALID_OUTPUT 表示结构或业务验收失败，仍保留已读取的证据供业务规则降级。 */
    public enum Status { SUCCEEDED, INVALID_OUTPUT, FAILED, WAITING_APPROVAL }

    /** 用于业务 HTTP 响应，只返回通过业务验收的值和可公开的失败说明。 */
    public View<R> view() { return new View<>(runId, status, value, failureReason, failureCode); }

    /** 业务调用方可直接返回的运行结果，进程内工具证据不会进入此视图。 */
    public record View<R>(Long runId, Status status, R value, String failureReason, AgentFailureCode failureCode) {}
}
