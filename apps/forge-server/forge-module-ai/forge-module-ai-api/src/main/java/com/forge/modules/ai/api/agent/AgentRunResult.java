package com.forge.modules.ai.api.agent;

import java.util.List;

/**
 * 统一运行结果及当前调用方可使用的实际工具观察。
 *
 * @param runId AI 模块持久化的统一运行 ID
 * @param status 运行记录终态，例如 SUCCEEDED 或 FAILED
 * @param answer 模型最终输出，业务方需要校验其内容
 * @param observations 实际完成的结构化工具结果
 * @param failureReason 由运行时清理后可公开的失败说明，可为空
 * @param failureCode 稳定失败分类，旧入口和成功时可为空
 */
public record AgentRunResult(Long runId, String status, String answer, List<ToolObservation> observations, String failureReason,
                             AgentFailureCode failureCode) {
    /** 兼容只提供答案和工具结果的调用方。 */
    public AgentRunResult(Long runId, String status, String answer, List<ToolObservation> observations) {
        this(runId, status, answer, observations, null, null);
    }

    /** 工具执行完成后产生的进程内结果，用原始步骤序号保持关联。 */
    public record ToolObservation(int sequence, String toolName, Object value) {
    }
}
