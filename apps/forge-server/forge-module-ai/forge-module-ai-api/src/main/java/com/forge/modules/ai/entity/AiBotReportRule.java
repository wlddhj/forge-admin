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

/** 本人岗位的周期汇报规则，受岗位行锁和版本保护，缺省关闭。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot_report_rule")
public class AiBotReportRule extends TenantBaseDO {
    /** 与岗位主键相同，不允许跨岗位复用。 */
    @TableId(type = IdType.INPUT)
    private Long botId;
    /** 仅启用时产生周期汇报事件。 */
    private Boolean enabled;
    private Long reviewerId;
    private Long recipientId;
    /** 首位积压件数达到此值时只向升级人提审，空值不升级。 */
    private Integer threshold;
    private Long escalationId;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
