package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/** AI 对照评测批次及试点记录。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_evaluation_batch")
public class AiEvaluationBatch extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 固定的评测集修订编号。 */
    private Long setId;
    /** 原后台任务编号，入队事务内补齐。 */
    private Long taskId;
    /** 按原配置重跑的来源批次。 */
    private Long originId;
    /** 评测目标业务 Agent。 */
    private Long agentId;
    /** 唯一差异项，字典 ai_evaluation_factor。 */
    private String factor;
    /** 不含密钥和技能正文的配置、绑定及指纹快照。 */
    private String planJson;
    /** 试点状态，字典 ai_evaluation_pilot。 */
    private String pilotState;
    /** 仅试点期间占用，同租户同一 Agent 仅一个。 */
    private Long activeAgentId;
    /** 仅现行正式版占用。同一租户、Agent、因素共用唯一索引。 */
    private Long releasedAgentId;
    /** 上一份同因素的正式批次，首版为空。 */
    private Long previousReleaseId;
    /** 正式版累计追加的指导，不含平台原文。 */
    private String releaseGuidance;
    /** 正式发布人，区别于启动试点的 publishBy。 */
    private Long releaseBy;
    /** 正式发布的时间。 */
    private LocalDateTime releaseTime;
    /** 正式发布的依据。 */
    private String releaseNote;
    /** 试点结束时的真实运行汇总，旧版结束的试点无快照。 */
    private String pilotMetrics;
    /** 确认试点的人。 */
    private Long publishBy;
    /** 试点生效时间。 */
    private LocalDateTime publishTime;
    /** 审阅报告后的试点依据。 */
    private String publishNote;
    /** 回退人。 */
    private Long rollbackBy;
    /** 回退时间。 */
    private LocalDateTime rollbackTime;
    /** 回退说明。 */
    private String rollbackNote;
    @TableLogic
    private Integer deleted;
}
