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

/** 单 Agent、团队主管与专家的租户独立绑定。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_tenant_skill_binding")
public class AiTenantSkillBinding extends TenantBaseDO {
    /** 记录主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 单 Agent 为零，团队为实际团队编号。 */
    private Long teamId;

    /** 主管为零，单 Agent 或团队专家为稳定的 Agent 编号。 */
    private Long agentId;

    /** 有序版本 JSON 数组。单 Agent 的空值沿用平台默认，空数组显式禁用。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String bindings;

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
