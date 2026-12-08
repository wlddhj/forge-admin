package com.forge.modules.ai.dto.team;

import lombok.Data;

import java.util.List;

/**
 * 团队成员项（保存入参 + 回显，agentCode/agentName 仅回显用）
 */
@Data
public class TeamMemberItem {

    private Long agentId;

    private String agentCode;

    private String agentName;

    private String memberRole;

    /** 工具策略。旧客户端省略此字段时沿用历史白名单规则。 */
    private TeamToolMode toolMode;

    /** SELECTED 的工具编码，其他模式使用空列表。 */
    private List<String> allowedTools;

    /** 仅回显。持久化策略有误时提示管理员选择新的策略。 */
    private String toolPolicyError;

    /** 专家内最大循环步数（NULL=取 Agent 配置） */
    private Integer maxSteps;

    private Integer sortOrder;
}
