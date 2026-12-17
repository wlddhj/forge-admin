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

/** 一个成功巡检事件对一名接收人的汇报，审批命令只引用编号和指纹。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_bot_report")
public class AiBotReport extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long botId;
    /** 事件键与接收人共同去重，拒绝后也不能用相同事件重发。 */
    private Long executionId;
    /** 自动汇报用此版本检测暂停或规则变更。 */
    private Integer revision;
    /** MANUAL 手动、SCHEDULE 周期完成、ESCALATED 积压升级。 */
    private String eventType;
    private Long ownerId;
    private Long reviewerId;
    private Long recipientId;
    /** 草稿 SHA-256。正文始终留在原执行流水。 */
    private String draftHash;
    /** 提审前身份失效的终态，避免恢复权限后悄悄发出。 */
    private Boolean blocked;
    /** 单独的审批运行，不改写生成草稿的原运行。 */
    private Long approvalRunId;
    /** 站内收件的提交凭据，未送达时为空。 */
    private LocalDateTime deliveredTime;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
