package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 对话和团队的待恢复队列。每一笔已提交的审批决定最多占一行，完成后移除。 */
@Data
@TableName("ai_agent_approval_resume")
public class AiAgentApprovalResume {
    @TableId(type = IdType.INPUT)
    private Long todoId;
    private Long runId;
    private Long tenantId;
    /** 当前恢复所授权的审批结果。 */
    private Boolean approved;
    /** 旧版本已经提交审批但无法确认是否执行过的任务，只能安全收尾。 */
    private Boolean legacyUnverified;
    /** QUEUED 等待领取，RUNNING 由持有有效租约的节点处理。 */
    private String status;
    private String leaseToken;
    private LocalDateTime leaseExpireTime;
    /** 重启或持久化故障后的累计领取次数。 */
    private Integer attempts;
    private LocalDateTime createTime;
}
