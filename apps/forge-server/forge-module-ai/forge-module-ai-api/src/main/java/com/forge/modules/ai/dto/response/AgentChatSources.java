package com.forge.modules.ai.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * 本人对话的按需来源。只含经当前授权核验的定位信息和最终回答中的综合判断，
 * 原始步骤、模型指令、成员汇报、外部响应和凭据均不传出。
 * issue 为空表示没有已知异常，retryTarget 仅在允许确认重试时存在。retryRunId 是已提交的下一轮编号。
 * 步骤用量只反映归档。teamBills 仅返回有个人账单权限的团队运行，空列表表示暂未查到账单。
 * recovery 非空时仅允许确认原题的分派恢复，禁止改题或降级为重新调度。
 */
public record AgentChatSources(String runId, String issue, Target retryTarget, String retryOfRunId, String retryRunId,
                               List<Skill> skills, List<Tool> tools, boolean restricted, boolean diagnostics,
                               int modelSteps, long tokensIn, long tokensOut, TeamResult teamResult,
                               Recovery recovery, List<MemberBill> teamBills) {
    /** 只展示服务端可核验的分派位置和名称。未完成成员按原依赖接续，只有总结失败时前两组均为空。 */
    public record Recovery(List<Assignment> failed, List<Assignment> waiting, List<Assignment> reused) {}

    /** ref 是轮次和轮内序号。同一成员的多次分派互相独立。 */
    public record Assignment(String ref, String name) {}

    /**
     * 当前运行的个人账单，agentId 为空是主管及公共节点。total 为账单数，actualCalls 仅计已发出。
     * 输入和输出只合计实报 token，estimated、missing 分别是估算和缺失笔数。
     * spent 为已结算元，held 为仍占用的预留元，pending 和 unpriced 为待核对与缺价笔数。
     */
    public record MemberBill(Long agentId, String name, long total, long actualCalls, long inputTokens,
                             long outputTokens, long estimated, long missing, BigDecimal spent, BigDecimal held,
                             long pending, long unpriced) {}

    /** 结构化团队本次总结。旧记录为空。missing 为缺失，omitted 为预算省略，hidden 为当前不可查看的判断数。 */
    public record TeamResult(List<Finding> findings, List<String> missing, List<String> omitted,
                             boolean unlinked, int hidden) {}

    /** 最终回答里的结论或待核实分歧，只有全部直接、间接来源仍可读才返回。 */
    public record Finding(String text, boolean conflict, List<Contribution> contributions) {}

    /** ref 为轮次和轮内分派编号，upstream 标明间接来源，toolSeqs 仅关联本次已授权的工具记录。 */
    public record Contribution(String ref, String name, boolean upstream, List<Integer> toolSeqs) {}

    /** 原目标的当前编码和名称。team 为真时只接受同一个团队。 */
    public record Target(boolean team, String code, String name) {}

    /** 本轮绑定的版本。独立运行不填角色，团队主管角色为 0，专家为原成员编号。 */
    public record Skill(String roleId, String ref, String name) {}

    /** 单次实际工具调用。原运行的已验证证据保留原步骤和来源编号，恢复运行从其后续号。 */
    public record Tool(String stepId, int seq, String agentId, String title, boolean mcp, boolean success,
                       List<Citation> citations, String sourceRunId) {}

    /** 只保留可核验的文档位置。index 是原列表的零基下标，过滤不可读文档后不能重新编号。 */
    public record Citation(int index, String documentId, String field, int start, int end) {}
}
