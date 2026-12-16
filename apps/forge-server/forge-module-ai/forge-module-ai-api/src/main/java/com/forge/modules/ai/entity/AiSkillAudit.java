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

/** 平台技能操作及审核记录。全局表排除 tenantId 字段，私有子类映射独立租户表。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_skill_audit", excludeProperty = "tenantId")
public class AiSkillAudit extends TenantBaseDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 平台技能编码。 */
    private String skillCode;

    /** 操作后的工作稿修订号。 */
    private Integer revision;

    /** 操作类型，字典 ai_skill_action。 */
    private String actionCode;

    /** 涉及的固定版本。 */
    private String skillRef;

    /** 本次操作对应的审核指纹。 */
    private String contentHash;

    /** 审核意见、停用原因或试跑摘要。 */
    private String commentText;

    /** 仅试跑时记录对照结果 JSON。 */
    private String trialReport;

    /** 创建人。 */
    private Long createBy;

    /** 更新人。 */
    private Long updateBy;

    /** 创建时间。 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 更新时间。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除标记，删除时为本行主键。 */
    @TableLogic(delval = "id")
    private Integer deleted;
}
