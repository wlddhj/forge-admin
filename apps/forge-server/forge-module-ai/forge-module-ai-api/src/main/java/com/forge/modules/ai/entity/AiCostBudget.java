package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** AI 成本周期预算策略。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_cost_budget")
public class AiCostBudget extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 模型编号，0 为租户总预算。 */
    private Long modelId;
    /** 每月预算人民币元，空表示仅计量。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal amount;
    /** 提醒比例，1 到 100。 */
    private Integer warningPercent;
    /** 启用金额硬限额时为 1。 */
    private Integer isHard;
    /** 配置版本，每次修改加一。 */
    private Integer revision;
    @TableLogic
    private Integer deleted;
}
