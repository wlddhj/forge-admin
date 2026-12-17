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
import java.time.LocalDateTime;

/** AI 单次模型调用账单，只保存用量与归属。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_cost_call")
public class AiCostCall extends TenantBaseDO {
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 服务端单次调用唯一键，重复回调按此去重。 */
    private String callKey;
    /** 调用开始所在月份首日，上海时间。 */
    private LocalDate monthStart;
    /** 执行用户，0 为系统任务。 */
    private Long userId;
    /** 调用来源，字典 ai_cost_source。 */
    private String source;
    /** 实际调用的模型编号。 */
    private Long modelId;
    /** 模型名称快照。 */
    private String modelName;
    /** 独立业务 Agent 或团队成员编号。 */
    private Long agentId;
    /** 团队编号。 */
    private Long teamId;
    /** 实际运行编号。 */
    private Long runId;
    /** 后台任务编号。 */
    private Long taskId;
    /** BOT 岗位编号。 */
    private Long botId;
    /** AI 定时任务编号。 */
    private Long jobId;
    /** BOT 或定时任务本次执行编号。 */
    private Long executionId;
    /** 调度窗口内的尝试序号，从 1 开始。 */
    private Integer attemptNo;
    /** 评测批次编号。 */
    private Long batchId;
    /** 有序技能版本标签，竖线分隔，账单按调用去重。 */
    private String skillRefs;
    /** 模型及单价和生效时间摘要。 */
    private String priceVersion;
    /** 采用的模型配置修订生效时间，历史模型可空。 */
    private LocalDateTime priceTime;
    /** 输入元每千 token，非正数为未配置。 */
    private BigDecimal inputPrice;
    /** 输出元每千 token，非正数为未配置。 */
    private BigDecimal outputPrice;
    /** 输入 token，缺失时为空或估算。 */
    private Long inputTokens;
    /** 输出 token，缺失时为空或估算。 */
    private Long outputTokens;
    /** 用量来源，字典 ai_cost_usage。 */
    private String usageType;
    /** 记账状态，字典 ai_cost_state。 */
    private String state;
    /** 本次原始预留金额，元。无单价时为 0。 */
    private BigDecimal reserved;
    /** 已结算人民币元，空表示费用未知。 */
    private BigDecimal amount;
    /** 上游请求成功为 1，尚未返回或未发出为空。 */
    private Integer isSuccess;
    /** 模型调用耗时，毫秒。 */
    private Long durationMs;
    /** 交给模型传输层的时间。 */
    private LocalDateTime sentTime;
    /** 调用收尾时间。 */
    private LocalDateTime finishTime;
    /** 人工核对依据。 */
    private String resolveNote;
    /** 人工核对时间。 */
    private LocalDateTime resolveTime;
    /** 人工核对人员编号。 */
    private Long resolveBy;
    @TableLogic
    private Integer deleted;
}
