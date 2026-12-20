package com.forge.modules.ai.dto.response;

import java.util.List;

/**
 * 本人对话的按需来源。只含经当前授权核验的定位信息，原始步骤、模型指令、外部响应和凭据均不传出。
 * issue 为空表示没有已知异常，retryTarget 仅在允许确认重试时存在。retryRunId 是已提交的下一轮编号。
 * 用量按有模型编号的归档步骤统计，缺少记账步骤时不代表没有消耗。
 */
public record AgentChatSources(String runId, String issue, Target retryTarget, String retryOfRunId, String retryRunId,
                               List<Skill> skills, List<Tool> tools, boolean restricted, boolean diagnostics,
                               int modelSteps, long tokensIn, long tokensOut) {
    /** 原目标的当前编码和名称。team 为真时只接受同一个团队。 */
    public record Target(boolean team, String code, String name) {}

    /** 本轮绑定的版本。独立运行不填角色，团队主管角色为 0，专家为原成员编号。 */
    public record Skill(String roleId, String ref, String name) {}

    /** 单次实际工具调用，顺序取运行序号。标题来自本地工具定义，MCP 标题含服务编码和已核对的仓库。 */
    public record Tool(String stepId, int seq, String agentId, String title, boolean mcp, boolean success,
                       List<Citation> citations) {}

    /** 只保留可核验的文档位置。index 是原列表的零基下标，过滤不可读文档后不能重新编号。 */
    public record Citation(int index, String documentId, String field, int start, int end) {}
}
