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

/** 本人验收并确认分享的脱敏方法。每次运行只保留一份，不存模型原文、思考过程和工具参数。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_experience")
public class AiExperience extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 同租户的原运行及其验收人。 */
    private Long runId;
    private Long userId;
    /** 下列三项均为服务端白名单片段，确认后冻结。 */
    private String title;
    private String description;
    private String instructions;
    /** 绑定租户、本人、来源和方法的确认指纹，不使用原问题或回答计算。 */
    private String fingerprint;
    /** 字典 ai_experience_state，只有 PENDING 可以继续处理。 */
    private String state;
    /** 仅驳回时填写，字典 ai_experience_reason。 */
    private String reason;
    /** 采纳或驳回的独立审阅人，撤回时为空。 */
    private Long reviewerId;
    /** 采纳后指向本租户的技能及初始工作稿指纹，后续改稿不覆写。 */
    private Long skillId;
    private String skillCode;
    private String draftHash;
    /** 本人验收并提交的时间。 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    /** 终态时代表审阅或撤回时间。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
