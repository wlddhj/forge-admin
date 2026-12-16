package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 通用 Agent 任务的执行流水。只保存业务关联与状态，不落输入模板、模型回答或 BOT 草稿。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_agent_job_execution")
public class AiAgentJobExecution extends ScheduleAttempt {
    /** 所属租户的原任务编号。 */
    private Long jobId;
    /** 触发人，仅用于手动提交与重试的权限复核。Quartz 为 0，运行身份始终为 0。 */
    private Long requesterId;
}
