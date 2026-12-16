package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** BOT 触发记录及逐次预算流水。试点中不允许更换租户或执行人。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot_execution")
public class AiBotExecution extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属岗位实例。 */
    private Long botId;
    /** 本次执行身份，手动操作时也是触发人。 */
    private Long ownerId;
    /** 按上海时间分钟去重，重试沿用原触发窗口。 */
    private LocalDateTime windowTime;
    /** 同一窗口从 1 开始，失败后显式重试递增。 */
    private Integer attemptNo;
    /** 触发方式 MANUAL、SCHEDULE 或 RETRY。 */
    private String triggerType;
    /** 触发时的岗位配置版本。 */
    private Integer revision;
    /** 排队、执行中、成功、失败、取消或跳过。 */
    private String state;
    /** 额度归属日，按上海时间计算。 */
    private LocalDate budgetDay;
    /** 本次额度状态 RESERVED 预留、USED 已用、RELEASED 已释放。 */
    private String budgetState;
    /** 触发时每日额度上限。 */
    private Integer dailyLimit;
    /** Agent 运行编号，启动前为空。 */
    private Long runId;
    /** 队列或执行截止时间，过期禁止自动重放。 */
    private LocalDateTime deadlineTime;
    /** 进入终态的时间。 */
    private LocalDateTime finishTime;
    /** 可公开的完成或失败说明，禁止写入原始异常。 */
    private String message;
    /** 仅成功后生成的本人汇报草稿，禁止自动发送。 */
    private String draft;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
