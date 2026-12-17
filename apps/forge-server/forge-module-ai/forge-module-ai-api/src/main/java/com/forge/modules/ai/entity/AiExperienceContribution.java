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

/** 本人另行申请贡献的租户侧凭证，拒绝和撤回均为终态。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_experience_contribution")
public class AiExperienceContribution extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 贡献者及其已采纳的原始候选。 */
    private Long userId;
    private Long candidateId;
    /** 本人确认的候选指纹。 */
    private String fingerprint;
    /** 字典 ai_contribution_state。 */
    private String state;
    /** 租户独立授权人。 */
    private Long reviewerId;
    /** 仅授权成功后关联平台副本与评测依据，平台无反向查询入口。 */
    private Long copyId;
    private Long batchId;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
