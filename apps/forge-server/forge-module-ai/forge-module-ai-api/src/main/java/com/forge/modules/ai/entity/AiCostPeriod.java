package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/** AI 成本月度累计，按上海时间分月。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_cost_period")
public class AiCostPeriod extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 模型编号，0 为租户合计。 */
    private Long modelId;
    /** 上海时区账期首日。 */
    private LocalDate monthStart;
    /** 已结算金额，元。 */
    private BigDecimal spent;
    /** 在途和待核对的预留金额，元。 */
    private BigDecimal reserved;
    /** 无法定价且尚未核对的调用数。 */
    private Integer uncovered;
    /** 待核对的调用数。 */
    private Integer pendingCount;
    @TableLogic
    private Integer deleted;
}
