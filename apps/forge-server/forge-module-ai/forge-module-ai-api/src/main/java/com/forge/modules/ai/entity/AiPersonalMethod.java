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

/** 本人确认保存的白名单步骤。与分享候选分别存储，删除或选用不触发分享。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_personal_method")
public class AiPersonalMethod extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所有人及其来源运行，不能由其他用户代存。 */
    private Long userId;
    private Long runId;
    /** 仅保存确认后的方法，不复制问答。 */
    private String title;
    private String description;
    private String instructions;
    /** 再次分享时核对来源和内容。 */
    private String fingerprint;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic(delval = "id")
    private Integer deleted;
}
