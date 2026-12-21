package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 自动化计划的只读视图。执行尝试、结果和写操作仍归属原任务或岗位。 */
public final class AutomationCenter {
    private AutomationCenter() {}

    /** AGENT 和 TEAM 共用定时任务表，BOT 使用独立的岗位编号。 */
    public enum Kind { AGENT, TEAM, BOT }

    /** 仅用于列表筛选。停止的定时任务和暂停的岗位统一匹配 PAUSED。 */
    public enum State { ACTIVE, PAUSED }

    /** 名称、类型、启停状态均可省略。租户、负责人和可用来源由服务端决定。 */
    @Getter
    @Setter
    public static class Query {
        @Size(max = 100, message = "任务名称最多 100 字")
        private String keyword;
        private Kind kind;
        private State state;
        @Min(1)
        private int pageNum = 1;
        @Min(1) @Max(100)
        private int pageSize = 20;
    }

    /** 只有读取本租户任务或本人岗位的权限才会打开相应查询分支。 */
    public record Access(Reader reader, boolean jobs, boolean bots) {}

    /** 两个来源共用更新时间倒序，类型和编号用于稳定翻页。 */
    public record Key(Kind kind, long id, LocalDateTime updatedAt) {}

    /** 名称和状态筛选后，每个可见类型的计划数。 */
    public record Count(Kind kind, long amount) {}

    /** 租户任务摘要不携带输入指令，最近运行的链接仍需在详情页再次鉴权。 */
    public record Job(long id, String jobName, String agentCode, String teamCode, String cronExpression,
                      int status, Long lastRunId, boolean lastRunReadable) {}

    /** 仅编辑已有任务时读取，返回原指令供回填，禁止写入其他租户。 */
    public record Settings(long id, String jobName, String agentCode, String teamCode,
                           String cronExpression, int status, String inputTemplate) {}

    /** job 与 bot 互斥。updatedAt 表示来源记录的更新时间。 */
    public record Row(Kind kind, LocalDateTime updatedAt, Job job, BotDtos.Job bot) {}

    /** total 按选中类型计算，counts 保留同一名称和状态下所有可读类型的数量。 */
    public record Page(List<Row> list, long total, Map<Kind, Long> counts) {}
}
