package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;
import org.apache.ibatis.annotations.AutomapConstructor;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 统一任务中心只读投影。不同来源的记录独立编号，待办单独统计。 */
public final class TaskCenter {
    private TaskCenter() {}

    public enum View { MINE, PENDING, RUNNING, FAILED, COMPLETED, SCHEDULED }
    public enum Source { TASK, JOB, BOT, AGENT, TEAM, TODO }
    public enum State { QUEUED, RUNNING, WAITING_APPROVAL, SUCCEEDED, FAILED, CANCELLED, SKIPPED, INVALID_OUTPUT }

    /** 日期按服务端业务日解释，两端都包含。请求不得指定用户、租户或可见范围。 */
    @Getter
    @Setter
    public static class Query {
        @NotNull(message = "请选择任务视图")
        private View view = View.MINE;
        private Source source;
        private State state;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate startDate;
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate endDate;
        @Min(value = 1, message = "页码必须大于零")
        private int pageNum = 1;
        @Min(value = 1, message = "每页至少一条")
        @Max(value = 100, message = "每页最多一百条")
        private int pageSize = 20;
    }

    /** 本人业务任务的类型和范围，不能跨业务类型套用授权。 */
    public record BusinessScope(String taskType, String scopeKey) {}

    /** 只由服务端构造，业务范围先按类型去重再复核。 */
    public record Access(Reader reader, boolean runs, boolean bots, boolean legacyApproval,
                         boolean reportApproval, Set<String> permissions, Map<String, Set<String>> scopes) {}

    /** 各视图在同一组条件下的总数。视图可重叠，待办不能计入任务总数。 */
    public record Counts(long mine, long pending, long running, long failed, long completed, long scheduled) {
        public long total(View view) {
            return switch (view) {
                case MINE -> mine;
                case PENDING -> pending;
                case RUNNING -> running;
                case FAILED -> failed;
                case COMPLETED -> completed;
                case SCHEDULED -> scheduled;
            };
        }
    }

    /**
     * recordId 是来源表的原编号。业务任务保留类型、范围和对象键，调度保留所属任务或岗位编号、
     * 窗口与尝试号。BOT 的 taskType 为岗位模板编码，不暴露仓库或工具。runId 仅为当前有权打开的运行。正文、草稿、输入和检查点均不进入列表。
     */
    public record Row(String source, String state, LocalDateTime createdAt, long recordId,
                      String title, String stage, LocalDateTime finishedAt, Integer completed, Integer total,
                      String taskType, String scopeKey, String subjectKey, Long targetId, LocalDateTime windowTime,
                      Integer attemptNo, String triggerType, Long runId, BotDtos.Capabilities capabilities) {
        /** SQL 只读取来源表的原始投影，模板能力由业务层按当前身份补充。 */
        @AutomapConstructor
        public Row(String source, String state, LocalDateTime createdAt, long recordId,
                   String title, String stage, LocalDateTime finishedAt, Integer completed, Integer total,
                   String taskType, String scopeKey, String subjectKey, Long targetId, LocalDateTime windowTime,
                   Integer attemptNo, String triggerType, Long runId) {
            this(source, state, createdAt, recordId, title, stage, finishedAt, completed, total, taskType,
                    scopeKey, subjectKey, targetId, windowTime, attemptNo, triggerType, runId, null);
        }

        /** 列表、详情和事件推送复用同一份能力说明，不携带身份编号或外部资源。 */
        public Row withCapabilities(BotDtos.Capabilities current) {
            return new Row(source, state, createdAt, recordId, title, stage, finishedAt, completed, total, taskType,
                    scopeKey, subjectKey, targetId, windowTime, attemptNo, triggerType, runId, current);
        }
    }

    /** 一次读取返回当前页和所有视图计数，时间均与原业务记录一致。 */
    public record Page(List<Row> records, Counts counts, long total) {}
}
