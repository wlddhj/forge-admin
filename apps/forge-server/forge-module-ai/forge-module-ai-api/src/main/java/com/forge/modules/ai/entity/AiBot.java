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

import java.time.LocalDateTime;

/** BOT 租户岗位实例。租户及负责人固定，服务身份单独绑定。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot")
public class AiBot extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 负责人用于管理岗位及归集费用，GitHub 查询只使用服务身份。 */
    private Long ownerId;
    /** GitHub 岗位绑定的不可登录身份，流程巡检为空。 */
    private Long identityId;
    /** 已确认的授权版本。每个尝试冻结原值，禁止改配后读取旧授权下的结果。 */
    private Integer identityRevision;
    /** 岗位模板编码，对应受控业务 Agent。 */
    private String templateCode;
    /** 本人设置的岗位名称。 */
    private String botName;
    /** 调度状态，PAUSED 暂停，ACTIVE 启用。 */
    private String state;
    /** 启用后的首次运行时刻，上海时间 HH:mm。 */
    private String firstTime;
    /** 首次运行后每隔 1 到 24 小时执行。 */
    private Integer intervalHours;
    /** 定时静默起点 HH:mm，含起点，空表示关闭。 */
    private String quietStart;
    /** 定时静默终点 HH:mm，不含终点，支持跨日。 */
    private String quietEnd;
    /** 每日 Agent 启动上限，手动、周期和重试共用。 */
    private Integer dailyLimit;
    /** 下一周期窗口，暂停时为空。 */
    private LocalDateTime nextFireTime;
    /** 配置和开关的并发版本，从 1 开始。 */
    private Integer revision;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
