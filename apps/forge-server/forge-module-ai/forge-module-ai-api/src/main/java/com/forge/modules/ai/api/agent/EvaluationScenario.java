package com.forge.modules.ai.api.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 业务 Agent 声明的只读评测模板。code 是跨版本稳定的场景标识，order 越小越靠前。
 * name 用于目录与历史报告，datasetName 是新建评测集的建议名称。样本必须为公开的合成数据。
 */
public record EvaluationScenario(String code, String name, int order, String datasetName, Strategy strategy, List<Sample> samples) {
    /** 输出契约按业务类型固定。FACT 沿用首版三字段协议，其他类型核对实际生成内容。 */
    public enum Strategy { FACT, SUMMARY, TITLE, TEMPLATE, SKILL }

    /** 已有事实类声明沿用原构造方式。 */
    public EvaluationScenario(String code, String name, int order, String datasetName, List<Sample> samples) {
        this(code, name, order, datasetName, Strategy.FACT, samples);
    }

    public EvaluationScenario {
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,23}") || name == null || name.isBlank()
                || datasetName == null || datasetName.isBlank() || datasetName.length() > 80
                || strategy == null || samples == null || samples.isEmpty() || samples.size() > 20
                || samples.stream().anyMatch(sample -> sample.sourceRunId() != null)) {
            throw new IllegalArgumentException("评测场景标识、名称或示例不合法");
        }
        samples = List.copyOf(samples);
    }

    /** 预期与禁止短语按正文匹配。只有事实题需证据和建议。可选来源仅记录授权运行编号，不复制原文。 */
    public record Sample(@NotBlank @Size(max = 80) String title, @NotBlank @Size(max = 2000) String input,
                         @NotBlank @Size(max = 4000) String mockResult,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> expected,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> forbidden,
                         @NotNull @Size(max = 240) String evidence, @NotNull @Size(max = 160) String action,
                         @JsonInclude(JsonInclude.Include.NON_NULL) @Positive Long sourceRunId) {
        /** 公开事实类示例。 */
        public Sample(String title, String input, String mockResult, List<String> expected,
                      List<String> forbidden, String evidence, String action) {
            this(title, input, mockResult, expected, forbidden, evidence, action, null);
        }

        /** 生成类示例不要求编造证据与后续建议。 */
        public Sample(String title, String input, String mockResult, List<String> expected, List<String> forbidden) {
            this(title, input, mockResult, expected, forbidden, "", "");
        }
    }
}
