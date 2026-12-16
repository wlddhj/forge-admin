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

/** 平台版本的定向授权。每次操作保留记录，撤销后不能再使用原授权。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_skill_grant")
public class AiSkillGrant extends TenantBaseDO {
    /** 记录主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 固定的平台发布版本引用。 */
    private String skillRef;

    /** 该条授权是否仍可使用。 */
    private Boolean granted;

    /** 创建时间。 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 更新时间。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除标记，绑定清空和授权撤销均保留原行。 */
    @TableLogic
    private Integer deleted;
}
