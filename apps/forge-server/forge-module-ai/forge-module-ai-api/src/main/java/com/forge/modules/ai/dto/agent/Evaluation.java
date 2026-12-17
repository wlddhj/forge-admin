package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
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

    /** 百分比按 0 到 100 表示。单组总 token 上限必填，人民币估算上限可选，无法核算时禁止通过对应门槛。 */
    public record Limits(@Min(0) @Max(100) int minStructure, @Min(0) @Max(100) int minBusiness,
                         @Min(0) @Max(100) int maxRejected, @Min(1) @Max(10000000) int maxTokens,
                         @DecimalMin("0.000001") @Digits(integer = 8, fraction = 6) BigDecimal maxCost) {}

    /** 样本顺序也是修订内容，提交后只能另建版本。 */
    public record Dataset(@NotBlank @Size(max = 80) String name, @NotBlank @Size(max = 24) String scenario,
                          @Valid @NotNull Limits limits, @NotNull @Size(min = 1, max = 20) List<@Valid @NotNull Sample> samples,
                          @JsonInclude(JsonInclude.Include.NON_NULL) Strategy strategy) {
        /** 保持首版事实类内容的序列化与指纹，缺省策略只解释为 FACT。 */
        public Dataset {
            if (strategy == Strategy.FACT) strategy = null;
        }
        public Dataset(String name, String scenario, Limits limits, List<Sample> samples) {
            this(name, scenario, limits, samples, null);
        }
        /** 新建、执行与复核都使用随版本冻结的规则类型。 */
        public Strategy grading() { return strategy == null ? Strategy.FACT : strategy; }
    }

    /** previousId 为空时新建，否则必须指向原系列最新版本。 */
    public record Save(@Positive Long previousId, @Valid @NotNull Dataset data,
                       @NotNull @AssertTrue(message = "请确认仅使用合成或经授权脱敏的内容") Boolean confirmed) {}

    /** 只发送操作者已确认的合成或脱敏测试重点。来源运行可选，不读取运行正文。 */
    public record Generate(@Positive long agentId, @NotBlank @Size(max = 24) String scenario,
                           @NotBlank @Size(max = 500) String focus, @Positive Long sourceRunId,
                           @NotNull @AssertTrue Boolean confirmed) {}
    /** 来源只包含服务端解析的 Agent 与脱敏分类。 */
    public record Source(Target target, String hint) {}
    /** 同场景可追加的最新版本，不包含题目正文。 */
    public record Destination(long id, String name, int revision, int sampleCount) {}
    /** 从运行进入时可选择新建或追加，现有版本始终保留。 */
    public record ImportOptions(Source source, List<Destination> destinations) {}
    /** 单次辅助复核只接受模型编号和外发确认，答案由服务端按批次、单侧编号读取。 */
    public record JudgeRequest(@Positive long modelId, @NotNull @AssertTrue Boolean confirmed) {}
    /** 0 至 100 分。记录独立的裁判模型、理由和时间，不参与候选门槛。 */
    public record Judgment(int score, String reason, long modelId, String modelName, LocalDateTime judgedAt) {}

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
    /** 试点、正式发布、回退与撤回共用的目标、评测指纹和操作依据。 */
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

    /** 目录只提供摘要。scenario 是稳定标识，scenarioName 由后端从业务定义解析。 */
    public record SetRow(long id, String seriesKey, int revision, String name, String scenario, String scenarioName,
                         int sampleCount,
                         String fingerprint, LocalDateTime createdAt) {}
    public record Batch(long id, long setId, String name, String scenario, String scenarioName, int revision,
                        int sampleCount, long agentId,
                        String factor, long taskId, String state, int completed, Long originId,
                        String pilotState, LocalDateTime createdAt) {}
    public record Page<T>(List<T> records, long total) {}

    /** 单侧原始答案仅进入有报告权限的接口。模型未报告的用量保留空值。 */
    public record ResultRow(long id, int sampleNo, String side, String outcome, String output, String reason,
                            int durationMs, Integer inputTokens, Integer outputTokens, BigDecimal cost,
                            String verdict, String comment, LocalDateTime reviewedAt, Judgment judgment) {}

    /** 以全量样本为分母，判定含调用失败；人工驳回率的分母仅为已复核数。 */
    public record Metrics(int total, int judged, int pendingReview, int reviewed, int rejected, int failed,
                          int structured, int passed, Integer p95Ms, long tokens, int usageCount, BigDecimal cost) {}
    /** 同版同因素的历史点保留两侧的版本指纹及统计。 */
    public record Point(long batchId, LocalDateTime createdAt, String baseHash, String candidateHash,
                        Metrics base, Metrics candidate) {}
    /**
     * 按真实运行计数。waiting 包含待审批，running 仅为运行中。模型步骤单独按次统计，
     * durationMs 为有耗时记录的 timed 次调用总毫秒数，missingUsage 含没有任何可核对步骤的运行。
     */
    public record PilotStats(int total, int succeeded, int failed, int invalid, int cancelled, int running,
                             int waiting, int calls, int timed, long durationMs, long tokensIn, long tokensOut,
                             int missingUsage, LocalDateTime lastStartTime) {}

    /** 结束试点后展示当时的统计，单价或用量不完整时估算金额（元）为空。历史试点可能没有统计。 */
    public record Rollout(PilotStats stats, BigDecimal cost, List<String> releaseBlockers, Long previousReleaseId,
                          LocalDateTime releaseTime, String releaseNote) {}

    /** 明细包含精确版本、人工意见、试点门槛与发布、回退留痕。未试点时 rollout 为空。 */
    public record Report(Batch batch, Dataset dataset, Plan plan, List<ResultRow> items,
                         Metrics base, Metrics candidate, List<Point> trend, List<String> blockers,
                         String publishNote, LocalDateTime publishTime, String rollbackNote, LocalDateTime rollbackTime,
                         Rollout rollout) {}
}
