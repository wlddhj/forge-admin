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

/** BOT 租户岗位实例。试点中不允许更换租户或执行人。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot")
public class AiBot extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 负责人兼执行用户，取当前登录人。 */
    private Long ownerId;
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
