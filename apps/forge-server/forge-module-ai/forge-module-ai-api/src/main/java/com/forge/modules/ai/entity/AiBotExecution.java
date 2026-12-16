package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** BOT 触发记录及逐次预算流水。试点中不允许更换租户或执行人。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot_execution")
public class AiBotExecution extends ScheduleAttempt {
    /** 所属岗位实例。 */
    private Long botId;
    /** 本次执行身份，手动操作时也是触发人。 */
    private Long ownerId;
    /** 触发时的岗位配置版本。 */
    private Integer revision;
    /** 额度归属日，按上海时间计算。 */
    private LocalDate budgetDay;
    /** 本次额度状态 RESERVED 预留、USED 已用、RELEASED 已释放。 */
    private String budgetState;
    /** 触发时每日额度上限。 */
    private Integer dailyLimit;
    /** 仅成功后生成的本人汇报草稿，禁止自动发送。 */
    private String draft;
}
