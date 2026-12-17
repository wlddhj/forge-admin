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

/**
 * 经用户明确确认的独立记忆。只记录来源坐标，不复制原对话或模型回答。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_memory")
public class AiMemory extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 个人所有者或首位租户发布人。 */
    private Long userId;
    /** PERSONAL 个人偏好，TENANT 租户事实，创建后禁止转移范围。 */
    private String scopeType;
    /** 触发词。个人偏好允许空字符串，表示通用。 */
    private String keyword;
    /** 经确认的纯文本，删除时置空字符串。 */
    private String content;
    /** 可选的个人来源运行，租户事实仅允许手工录入。 */
    private Long sourceRunId;
    /** 本人普通对话的助手回复主键，与来源运行互斥。只保留编号，不随原会话删除。 */
    private Long sourceReplyId;
    /** 达到该时刻即不再参与召回。 */
    private LocalDateTime expireTime;
    /** 每次纠错和删除递增，旧审批不能引用新版本。 */
    private Integer revision;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
