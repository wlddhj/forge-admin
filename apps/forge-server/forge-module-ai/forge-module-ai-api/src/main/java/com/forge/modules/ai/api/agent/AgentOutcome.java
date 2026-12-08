package com.forge.modules.ai.api.agent;

import java.util.List;

/** 类型化业务结果。等待审批时 value 为已校验的提议，runId 可用于查询后续执行状态。 */
public record AgentOutcome<R>(Long runId, Status status, R value, List<AgentRunResult.ToolObservation> observations) {
    public AgentOutcome {
        observations = List.copyOf(observations);
    }

    /** INVALID_OUTPUT 保留已读取的证据，供业务规则降级。 */
    public enum Status { SUCCEEDED, INVALID_OUTPUT, FAILED, WAITING_APPROVAL }
}
