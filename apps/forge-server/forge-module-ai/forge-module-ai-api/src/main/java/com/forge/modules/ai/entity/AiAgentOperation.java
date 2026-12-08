package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 每个写运行冻结一条本地命令。主键沿用 runId，事务重试和重复调度均使用同一个操作 ID。 */
@Data
@TableName("ai_agent_operation")
public class AiAgentOperation {
    @TableId(type = IdType.INPUT)
    private Long runId;
    private Long tenantId;
    private String agentCode;
    private Integer commandVersion;
    private String resourceType;
    private String resourceId;
    private String source;
    private Long requesterId;
    private Long approverId;
    /** 仅用于执行，禁止作为通用运行详情或步骤返回。 */
    private String commandJson;
    /** WAITING 等待审批，READY 可恢复，DONE/FAILED/REJECTED 为终态。 */
    private String status;
    /** 失败重试次数及最早可再次领取的本地时间。 */
    private Integer attempts;
    private LocalDateTime nextAttempt;
}
