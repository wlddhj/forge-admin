package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/** BOT 触发记录及逐次预算流水。租户及负责人固定，服务身份单独绑定。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot_execution")
public class AiBotExecution extends ScheduleAttempt {
    /** 所属岗位实例。 */
    private Long botId;
    /** 负责人用于管理岗位及归集费用，GitHub 查询只使用服务身份。 */
    private Long ownerId;
    /** GitHub 岗位绑定的不可登录身份，流程巡检为空。 */
    private Long identityId;
    /** 已确认的授权版本。每个尝试冻结原值，禁止改配后读取旧授权下的结果。 */
    private Integer identityRevision;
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
