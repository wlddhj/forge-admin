package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableField;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * AI Agent 人工介入待办实体
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_agent_todo")
public class AiAgentTodo extends TenantBaseDO {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private String title;

    private String content;

    private String status;

    /** 业务指定候选用户的 JSON 数组。旧通用待办为空，沿用权限码授权。 */
    private String approverIds;

    /** 服务端在创建首次审批待办时冻结复用范围指纹。旧待办和普通审批为空，禁止随待办接口返回。 */
    @JsonIgnore
    private String approvalScope;

    private Long handlerId;

    private String handlerName;

    private String handleComment;

    private LocalDateTime handleTime;

    /** 向业务候选人展示已批准命令的执行进度，仅在待办列表中批量填充。 */
    @TableField(exist = false)
    private String runStatus;
    /** BOT 汇报必须另行鉴权读取正文，列表和通用审批日志只携带标识。 */
    @TableField(exist = false)
    private Boolean botReport;
    /** 已授权业务操作的失败原因，供审批人查看结果。 */
    @TableField(exist = false)
    private String runError;

    @TableLogic
    private Integer deleted;
}
