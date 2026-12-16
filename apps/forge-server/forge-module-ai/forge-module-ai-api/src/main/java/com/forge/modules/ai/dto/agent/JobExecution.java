package com.forge.modules.ai.dto.agent;

import java.time.LocalDateTime;

/**
 * 租户任务的调度尝试，不含指令、模型回答和执行人。时间对外为秒级时间戳。
 * retryable 表示失败且没有后继尝试，提交重试时仍须重查状态。
 * approvalHandoff 表示执行权已移交，调度入口不能再取消或重试。
 * approvalStatus 为最近一轮待办的结论。即便驳回，图也可能正常生成说明并结束。
 * 此时 state 和 finishTime 展示关联运行的进度和实际结束时间，原调度流水保留移交事实。
 */
public record JobExecution(long id, LocalDateTime windowTime, int attemptNo, String triggerType,
                           String state, Long runId, LocalDateTime createTime, LocalDateTime finishTime,
                           String message, boolean retryable, boolean approvalHandoff, String approvalStatus) {
    /** 恢复后可能再次进入待办。只显示当前阶段，办理审批本身不能当作运行成功。 */
    public JobExecution {
        if (approvalHandoff) {
            retryable = false;
            if ("INVALID_OUTPUT".equals(state)) state = "FAILED";
            if ("WAITING_APPROVAL".equals(state) || "RUNNING".equals(state)) finishTime = null;
            boolean rejected = "REJECTED".equals(approvalStatus);
            message = switch (state) {
                case "WAITING_APPROVAL" -> runId == null ? "关联运行不可用，无法确认移交后的结果"
                        : "等待人工审批，办理后将在此更新进度";
                case "RUNNING" -> rejected ? "审批已驳回，正在结束本轮" : "审批已办理，正在继续执行";
                case "SUCCEEDED" -> rejected ? "运行已结束，被驳回的操作未执行" : "审批后运行已完成";
                case "FAILED" -> "审批后执行失败，请核对关联运行";
                case "CANCELLED" -> "审批后运行已取消";
                default -> "请核对关联运行";
            };
        }
    }
}
