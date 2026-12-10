package com.forge.modules.contract.dto;

import java.util.List;

/** 合同草稿评审报告与当前正文定位所需的接口数据。 */
public final class ContractReviewDtos {
    private ContractReviewDtos() {}

    /** 风险级别，按高、中、低排序，对应合同评审风险字典。 */
    public enum Level { HIGH, MEDIUM, LOW }

    /** 正文文本块编号从 1 开始，同一内容指纹下保持稳定。 */
    public record Paragraph(int number, String text) {}

    /** 在编号对应的已评审文本块中可逐字核验的引用。 */
    public record Evidence(int paragraph, String quote) {}

    /** 单项发现。缺失类发现可以没有原文，须说明核查事项。 */
    public record Finding(Level level, String topic, String issue, String suggestion, List<Evidence> evidence) {}

    /** 后台任务保存的报告，只保留风险及必要的原文引用。 */
    public record Report(Long contractId, Integer templateVersionNo, String revision, String rulesVersion, String reviewProfile,
                         List<Finding> findings) {}

    /** 过期报告保留历史引用，paragraphs 只在当前正文与被评审内容相符时返回。 */
    public record ReportView(Report report, boolean stale, List<Paragraph> paragraphs) {}
}
