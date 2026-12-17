package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDateTime;
import java.util.List;

/** BOT 站内汇报。调用方只选择人员和升级条件，不得提供正文、租户、审批结果或事件标识。 */
public final class BotReportDtos {
    private BotReportDtos() {}

    /** 选人仅展示可见成员的昵称和编号，不暴露角色、权限来源或套餐信息。 */
    public record Candidate(Long id, String nickname) {}

    /** 审批人已排除负责人。常规和升级接收人共用接收候选列表。 */
    public record Candidates(List<Candidate> reviewers, List<Candidate> recipients) {}

    /** 单次提交。指定一名审批人和一名接收人，负责人不能自审。 */
    public record Submit(@NotNull @Positive Long reviewerId, @NotNull @Positive Long recipientId) {}

    /** 周期规则。revision 为岗位版本，关闭时清除所有人选。升级阈值单位为件，须与升级人同时配置。 */
    public record Rule(@NotNull @Positive Integer revision, @NotNull Boolean enabled,
                       @Positive Long reviewerId, @Positive Long recipientId,
                       @Min(1) @Max(1000000) Integer threshold, @Positive Long escalationId) {}

    /** 收发箱摘要，不包含正文、签名或模型内容。审批执行编号在提审前为空。 */
    public record Summary(long id, long executionId, long ownerId, long reviewerId, long recipientId,
                          String eventType, String state, Long approvalRunId, LocalDateTime createTime,
                          LocalDateTime deliveredTime) {}
}
