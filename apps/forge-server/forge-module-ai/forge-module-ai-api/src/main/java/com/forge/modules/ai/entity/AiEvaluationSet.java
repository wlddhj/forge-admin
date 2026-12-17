package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** AI 评测集不可变修订。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_evaluation_set")
public class AiEvaluationSet extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 同一评测集各版本的稳定编号。 */
    private String seriesKey;
    /** 修订号，从一开始只追加。 */
    private Integer revision;
    /** 评测集名称。 */
    private String name;
    /** 场景，字典 ai_evaluation_scenario。 */
    private String scenario;
    /** 本版样本数量。 */
    private Integer sampleCount;
    /** 已确认的合成或脱敏样本、评分规则及通过门槛。 */
    private String content;
    /** 本版内容 SHA-256。 */
    private String fingerprint;
    @TableLogic
    private Integer deleted;
}
