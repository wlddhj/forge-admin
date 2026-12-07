package com.forge.modules.ai.api.agent;

import java.util.List;

/**
 * 统一运行结果及当前调用方可使用的实际工具观察。
 *
 * @param runId AI 模块持久化的统一运行 ID
 * @param status 运行记录终态，例如 SUCCEEDED 或 FAILED
 * @param answer 模型最终输出，业务方需要校验其内容
 * @param observations 实际完成的结构化工具结果
 */
public record AgentRunResult(Long runId, String status, String answer, List<ToolObservation> observations) {

    /** 工具执行完成后产生的进程内结果，用原始步骤序号保持关联。 */
    public record ToolObservation(int sequence, String toolName, Object value) {
    }
}
