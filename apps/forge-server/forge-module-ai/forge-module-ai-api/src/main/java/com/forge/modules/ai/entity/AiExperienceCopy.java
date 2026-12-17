package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 租户授权后生成的独立平台副本，不记录租户、原运行、业务标识或租户技能。 */
@Data
@TableName("ai_experience_copy")
public class AiExperienceCopy {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 服务端重新生成的通用方法和独立指纹。 */
    private String title;
    private String description;
    private String instructions;
    private String fingerprint;
    /** 仅保留配对自动评测计数，排除评测集、输出、费用和模型信息。 */
    private Integer samples;
    private Integer basePass;
    private Integer candidatePass;
    /** 回避校验仅供服务内部使用，绝不返回给审阅页面。 */
    private String salt;
    private String authorGuard;
    private String approverGuard;
    /** 平台审阅状态和处理人。 */
    private String state;
    private Long reviewerId;
    /** 采纳仅关联新建的平台工作稿。 */
    private Long skillId;
    private String skillCode;
    private String draftHash;
    /** 平台独立审计字段，副本由系统创建。 */
    private Long createBy;
    private Long updateBy;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
