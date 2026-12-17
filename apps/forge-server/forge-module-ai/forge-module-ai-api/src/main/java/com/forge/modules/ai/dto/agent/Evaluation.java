package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 评测只接受经确认的样例和一个对照变量，租户、权限、版本指纹及自动评分由服务端决定。 */
public final class Evaluation {
    private Evaluation() {}

    /** 预期事实和禁止结论按短语逐项检查。证据必须能在模拟结果中逐字找到。 */
    public record Sample(@NotBlank @Size(max = 80) String title, @NotBlank @Size(max = 2000) String input,
                         @NotBlank @Size(max = 4000) String mockResult,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> expected,
                         @NotNull @Size(min = 1, max = 10) List<@NotBlank @Size(max = 160) String> forbidden,
                         @NotBlank @Size(max = 240) String evidence, @NotBlank @Size(max = 160) String action) {}

    /** 百分比按 0 到 100 表示。单组总 token 上限必填，人民币估算上限可选，无法核算时禁止通过对应门槛。 */
    public record Limits(@Min(0) @Max(100) int minStructure, @Min(0) @Max(100) int minBusiness,
                         @Min(0) @Max(100) int maxRejected, @Min(1) @Max(10000000) int maxTokens,
                         @DecimalMin("0.000001") @Digits(integer = 8, fraction = 6) BigDecimal maxCost) {}

    /** 样本顺序也是修订内容，提交后只能另建版本。 */
    public record Dataset(@NotBlank @Size(max = 80) String name, @NotNull @Pattern(regexp = "WORKFLOW|CONTRACT") String scenario,
                          @Valid @NotNull Limits limits, @NotNull @Size(min = 1, max = 20) List<@Valid @NotNull Sample> samples) {}

    /** previousId 为空时新建，否则必须指向原系列最新版本。 */
    public record Save(@Positive Long previousId, @Valid @NotNull Dataset data,
                       @NotNull @AssertTrue(message = "请确认仅使用合成或经授权脱敏的内容") Boolean confirmed) {}

    /** 模型对比要求两个编号，指导对比只填新增指导，技能对比空引用表示不绑定。 */
    public record Choice(@NotNull @Pattern(regexp = "MODEL|CONFIG|SKILL") String factor,
                         @Positive Long baseModel, @Positive Long candidateModel,
                         @Size(max = 1000) String guidance, @Size(max = 80) String baseSkill,
                         @Size(max = 80) String candidateSkill) {
        @JsonAnySetter
        public void reject(String key, Object value) { throw new IllegalArgumentException("存在不支持的对照项"); }
    }

    /** 运行请求只能选择已固定的评测集和已部署 Agent。 */
    public record Start(@Positive long setId, @Positive long agentId, @Valid @NotNull Choice choice) {}
    /** 逐项人工意见不覆盖自动判定。 */
    public record Review(@NotNull @Pattern(regexp = "ACCEPT|REJECT") String verdict,
                         @NotBlank @Size(max = 300) String comment) {}
    /** 试点和回退二次确认目标与评测指纹。 */
    public record Pilot(@Positive long agentId, @NotBlank @Size(max = 64) String fingerprint,
                        @NotBlank @Size(max = 300) String note) {}

    /** 可供评测的 Agent、模型和具名技能版本，禁止下发凭据及技能正文。 */
    public record Target(long id, String name, String scenario) {}
    public record ModelOption(long id, String name) {}
    public record SkillOption(String ref, String name) {}
    public record Options(List<Target> agents, List<ModelOption> models, List<SkillOption> skills) {}

    /** 仅保存模型可公开摘要与调用参数指纹，单价单位为元每千 token。 */
    public record Model(long id, String name, String fingerprint, BigDecimal inputPrice, BigDecimal outputPrice) {}
    /** 两侧完全独立的版本标识，技能引用始终保持原顺序。 */
    public record Arm(Model model, List<String> skills, String fingerprint) {}
    /** 原绑定及继承状态用于试点时的比较更新，配置指纹包含运行指导、模板、技能和评分版本。 */
    public record Plan(Start start, String setHash, String agentName, String revision, boolean inherited,
                       List<String> previous, Arm base, Arm candidate, boolean matchesBaseline, String fingerprint) {}

    /** 后台任务只持有当前批次的定位符，通用结果接口不暴露评测正文。 */
    public record Ticket(long batchId) {}
    public record Checkpoint(int saved) {}

    /** 目录只提供摘要。 */
    public record SetRow(long id, String seriesKey, int revision, String name, String scenario, int sampleCount,
                         String fingerprint, LocalDateTime createdAt) {}
    public record Batch(long id, long setId, String name, String scenario, int revision, int sampleCount, long agentId,
                        String factor, long taskId, String state, int completed, Long originId,
                        String pilotState, LocalDateTime createdAt) {}
    public record Page<T>(List<T> records, long total) {}

    /** 单侧原始答案仅进入有报告权限的接口。模型未报告的用量保留空值。 */
    public record ResultRow(long id, int sampleNo, String side, String outcome, String output, String reason,
                            int durationMs, Integer inputTokens, Integer outputTokens, BigDecimal cost,
                            String verdict, String comment, LocalDateTime reviewedAt) {}

    /** 以全量样本为分母，判定含调用失败；人工驳回率的分母仅为已复核数。 */
    public record Metrics(int total, int judged, int pendingReview, int reviewed, int rejected, int failed,
                          int structured, int passed, Integer p95Ms, long tokens, int usageCount, BigDecimal cost) {}
    /** 同版同因素的历史点保留两侧的版本指纹及统计。 */
    public record Point(long batchId, LocalDateTime createdAt, String baseHash, String candidateHash,
                        Metrics base, Metrics candidate) {}
    /** 明细包含精确版本、人工意见、试点门槛与回退留痕。 */
    public record Report(Batch batch, Dataset dataset, Plan plan, List<ResultRow> items,
                         Metrics base, Metrics candidate, List<Point> trend, List<String> blockers,
                         String publishNote, LocalDateTime publishTime, String rollbackNote, LocalDateTime rollbackTime) {}
}
