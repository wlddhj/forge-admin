package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI Agent 运行记录实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_agent_run")
public class AiAgentRun extends TenantBaseDO {

    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_WAITING_APPROVAL = "WAITING_APPROVAL";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    /** 已收到模型回答，但未通过结构或业务结果校验。 */
    public static final String STATUS_INVALID_OUTPUT = "INVALID_OUTPUT";
    public static final String STATUS_CANCELLED = "CANCELLED";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long agentId;

    /** 仅真实业务运行命中试点时写入，审批恢复沿用。运行接口不传出评测批次。 */
    @JsonIgnore
    private Long pilotBatchId;

    /** 团队协作运行时指向 ai_agent_team.id（此时 agentId 为空） */
    private Long teamId;

    private Long conversationId;

    /** 用户确认重试的原对话运行。全局唯一且可空，在首次模型或工具调用前防止并发重复执行。 */
    private Long retryOfRunId;

    /** 所属业务长任务。仅供内部聚合，不通过运行接口泄露上层任务编号。 */
    @JsonIgnore
    private Long parentTaskId;

    private Long userId;

    private String triggerType;

    private String status;

    private String lastNode;

    private String errorMsg;

    /** 业务或对话 Agent 失败分类，旧运行和成功时可以为空。 */
    private String failureCode;

    /** 本轮技能指纹及业务阶段、指令版本与预算的 JSON 快照，不含业务输入和提示词正文。 */
    private String executionProfile;

    private String inputSummary;

    /** 对话的最终回答，或业务代码提供的可持久化完成摘要。 */
    private String finalAnswer;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    @TableLogic
    private Integer deleted;

    /** 团队名称（查询时填充，非表字段） */
    @TableField(exist = false)
    private String teamName;

    /** 对话回看按审批和失败步骤汇总的安全提示码。运行成功时也可能有查询失败。 */
    @TableField(exist = false)
    private String chatIssue;

    /** 仅本人对话回看和状态同步时填充，审批结果与运行终态分别展示。 */
    @TableField(exist = false)
    private ChatApprovalDtos.State chatApproval;
}
