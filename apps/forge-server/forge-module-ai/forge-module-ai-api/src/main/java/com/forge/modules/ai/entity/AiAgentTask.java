package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 通用 Agent 后台任务，保存租约、业务输入、进度及可恢复的结果。 */
@Data
@TableName("ai_agent_task")
public class AiAgentTask {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long userId;
    /** 部署时注册的任务类型与业务范围。 */
    private String taskType;
    private String scopeKey;
    /** 业务对象键，供任务列表筛选和回到业务编辑器。 */
    private String subjectKey;
    private String title;
    /** QUEUED、RUNNING、SUCCEEDED 或 FAILED。 */
    private String status;
    private Integer completedCount;
    private Integer totalCount;
    private String message;
    /** 失败时关联的 Agent 单轮运行编号，可为空。 */
    private Long runId;
    /** 活跃任务的并发分组，进入终态后清空。 */
    private String activeKey;
    /** 只有持有当前令牌且租约仍有效的工作线程可以写入结果。 */
    private String leaseToken;
    private LocalDateTime leaseExpireTime;
    /** 首次领取后固定的截止时间，安全接管时沿用。 */
    private LocalDateTime deadlineTime;
    /** 当前步骤截止时间。保存该步时清空。 */
    private LocalDateTime stepDeadlineTime;
    /** 已开始但还未保存检查点的步骤，租约丢失时须由发起人决定是否再次调用。 */
    private Boolean stepInFlight;
    private String inputJson;
    private String checkpointJson;
    private String resultJson;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;
}
