package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 调度尝试的公共字段。不同来源独立存储，编号仅在各自的租户与来源内解析。 */
@Data
@EqualsAndHashCode(callSuper = true)
public abstract class ScheduleAttempt extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 业务触发窗口，BOT 按分钟，任务按秒，重试沿用原触发窗口。 */
    private LocalDateTime windowTime;
    /** 同一窗口从 1 开始，失败后显式重试递增。 */
    private Integer attemptNo;
    /** 触发方式 MANUAL、SCHEDULE 或 RETRY。 */
    private String triggerType;
    /** 排队、执行中、成功、失败、取消、跳过或移交审批。 */
    private String state;
    /** Agent 运行编号，启动前为空。 */
    private Long runId;
    /** 队列或执行截止时间，过期禁止自动重放。 */
    private LocalDateTime deadlineTime;
    /** 进入终态的时间。 */
    private LocalDateTime finishTime;
    /** 可公开的完成或失败说明，禁止写入原始异常。 */
    private String message;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
