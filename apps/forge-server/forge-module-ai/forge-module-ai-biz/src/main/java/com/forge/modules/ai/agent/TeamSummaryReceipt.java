package com.forge.modules.ai.agent;

import java.util.List;

/**
 * 结构化团队总结的服务端索引，随总结步骤归档。只保存最终回答中的区间、原分派和核验依据，
 * 不复制成员结论、工具参数、文档正文或模型返回。来源抽屉每次打开时重新核验。
 *
 * @param planVersion 当时的团队成员和分工指纹
 * @param answerHash 最终回答指纹，用于防止截断或错配时按错误位置展示结论
 * @param deliveries 总结前通过权限校验的交付，包括供多级交接复核的上游
 * @param missing 缺少有效交付的分派
 * @param omitted 已交付但超出本次总结输入预算的分派
 * @param findings 可逐条回看来源的结论与待核实分歧
 * @param unlinked 总结模型未返回可核验的逐条关联
 */
public record TeamSummaryReceipt(String planVersion, String answerHash, List<Delivery> deliveries,
                                 List<String> missing, List<String> omitted, List<Span> findings, boolean unlinked) {
    /** 分派用「轮次.轮内位置」定位。parents 为直接上游，tools 为去重的工具名，calls 为调用次数，hits 为原文档坐标数。 */
    public record Delivery(String ref, String agentId, String name, List<String> parents, List<String> tools, int calls, int hits) {}

    /** 结论正文对应最终回答的 UTF-16 左闭右开区间。争议项须有至少两项独立分派，来源只允许本次实际输入。 */
    public record Span(int start, int end, boolean conflict, List<String> sources) {}
}
