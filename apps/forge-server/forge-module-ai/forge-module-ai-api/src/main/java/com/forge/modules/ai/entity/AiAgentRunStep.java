package com.forge.modules.ai.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.forge.modules.ai.dto.response.AgentProgressFrame;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI Agent 运行步骤明细实体（仅插入，无逻辑删除）
 */
@Data
@TableName("ai_agent_run_step")
public class AiAgentRunStep {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    private Integer seq;

    private String nodeName;

    private String stepType;

    private Long modelId;

    private String toolName;

    private String stepInput;

    private String stepOutput;

    private Integer tokensIn;

    private Integer tokensOut;

    private Integer durationMs;

    private String status;

    /** 审计表沿用 error 列名。 */
    @TableField("error")
    private String errorMsg;

    private Long tenantId;

    private LocalDateTime createTime;

    /** 仅团队的授权运行详情附带与对话一致的安全展示字段。兼容无分派位置的旧记录。 */
    @TableField(exist = false)
    private AgentProgressFrame teamProgress;
}
