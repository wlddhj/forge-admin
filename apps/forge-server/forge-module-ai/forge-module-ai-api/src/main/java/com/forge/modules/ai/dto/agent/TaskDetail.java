package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.dto.agent.TaskCenter.Row;

import java.time.LocalDateTime;
import java.util.List;

/** 任务详情只返回状态历史和已授权的入口，正文、检查点、审批意见和执行身份均由原服务管理。 */
public final class TaskDetail {
    private TaskDetail() {}

    /** 序号为十进制字符串，跨来源合并时允许跳号，前端不得转为浮点数。 */
    public record Event(String sequence, String kind, String state, Integer completed, Integer total,
                        String stage, LocalDateTime occurredAt) {}

    /** 只列同一窗口的尝试。切换时用原来源和执行编号重新鉴权。 */
    public record Attempt(long recordId, int attemptNo, String state, LocalDateTime createdAt,
                          LocalDateTime finishedAt) {}

    /** 审批仅跳转原待办，重试 BOT 时使用当前配置版本。所有写操作仍由原入口复核。 */
    public record Actions(boolean cancel, boolean retry, boolean draft, Long todoId, Integer revision) {}

    /** reset 时丢弃本地历史，truncated 表示仅保留最近一段。其余字段每次都是完整快照。 */
    public record Snapshot(Row row, String cursor, boolean reset, boolean truncated, List<Event> events,
                           LocalDateTime heartbeatAt, String currentStep, List<Attempt> attempts,
                           List<Long> runIds, Actions actions) {}

    /** 内部关联键不出服务层。调度移交后需区分原执行状态与关联运行的即时状态。 */
    public record Anchor(String originalState, Long runId, String runState, LocalDateTime heartbeatAt,
                         String currentStep, Integer revision) {}
}
