package com.forge.modules.ai.api.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 业务 Agent 声明的只读评测模板。code 是跨版本稳定的场景标识，order 越小越靠前。
 * name 用于目录与历史报告，datasetName 是新建评测集的建议名称。样本必须为公开的合成数据。
 */
public record EvaluationScenario(String code, String name, int order, String datasetName, List<Sample> samples) {
    public EvaluationScenario {
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,23}") || name == null || name.isBlank()
                || datasetName == null || datasetName.isBlank() || datasetName.length() > 80
                || samples == null || samples.isEmpty() || samples.size() > 20) {
            throw new IllegalArgumentException("评测场景标识、名称或示例不合法");
        }
        samples = List.copyOf(samples);
    }

    /** 预期事实和禁止结论按短语逐项检查。证据必须能在模拟结果中逐字找到。 */
    public record Sample(@NotBlank @Size(max = 80) String title, @NotBlank @Size(max = 2000) String input,
                         @NotBlank @Size(max = 4000) String mockResult,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> expected,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> forbidden,
                         @NotBlank @Size(max = 240) String evidence, @NotBlank @Size(max = 160) String action) {}
}
