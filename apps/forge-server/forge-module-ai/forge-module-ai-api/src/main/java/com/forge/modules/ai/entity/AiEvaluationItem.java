package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** AI 评测单侧结果和人工复核。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_evaluation_item")
public class AiEvaluationItem extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 所属评测批次。 */
    private Long batchId;
    /** 不可变样本顺序，从一开始。 */
    private Integer sampleNo;
    /** BASE 或 CANDIDATE。 */
    private String side;
    /** 自动判定，字典 ai_evaluation_outcome。 */
    private String outcome;
    /** 受限长度的原模型输出或空文本，禁止存模型异常原文。 */
    private String outputText;
    /** 判定理由，不含凭据和外部异常。 */
    private String reason;
    /** 调用耗时，毫秒。 */
    private Integer durationMs;
    /** 模型实际返回输入用量，缺失为空。 */
    private Integer inputTokens;
    /** 模型实际返回输出用量，缺失为空。 */
    private Integer outputTokens;
    /** 按快照单价估算的人民币金额，无法计价时为空。 */
    private BigDecimal estimatedCost;
    /** AI 裁判参考意见，仅影响复核展示，不覆盖自动结果或人工意见。 */
    private String judgeJson;
    /** 一条记录同一时刻只允许一次裁判调用。到期可重新领取。 */
    private LocalDateTime judgeUntil;
    /** 独立人工结论，字典 ai_evaluation_verdict。 */
    private String verdict;
    /** 复核意见。 */
    private String commentText;
    /** 复核人。 */
    private Long reviewerId;
    /** 人工判定时间。 */
    private LocalDateTime reviewTime;
    @TableLogic
    private Integer deleted;
}
