package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** 平台技能及当前工作稿。全局表排除 tenantId 字段，私有子类映射独立租户表。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ai_skill", excludeProperty = "tenantId")
public class AiSkill extends TenantBaseDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 全局唯一的技能编码。 */
    private String skillCode;

    /** 技能名称。 */
    private String skillName;

    /** 适用场景。 */
    private String description;

    /** 仅作为文本使用的工作方法。 */
    private String instructions;

    /** 编码、名称、场景与正文的审核指纹。 */
    private String contentHash;

    /** 每次保存和流转递增的修订号。 */
    private Integer revision;

    /** 工作稿状态，字典 ai_skill_state。 */
    private String state;

    /** 当前工作稿作者，禁止自审。 */
    private Long authorId;

    /** 本次送审人，禁止自审。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long submitterId;

    /** 本次审核人。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long reviewerId;

    /** 最近一次发布序号，未发布为零。 */
    private Integer latestVersion;

    /** 本次修订的固定样例对照试跑结果 JSON。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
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
