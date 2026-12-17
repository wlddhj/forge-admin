package com.forge.modules.ai.dto.skill;

import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 经验的三种可见范围分别投影，平台接口没有来源运行或租户标识。 */
public final class ExperiencePlus {
    private ExperiencePlus() {}

    private static final String HASH = "[0-9a-f]{64}";

    /** 仅本人可查看或插入输入框的已确认步骤。 */
    public record Method(Long id, Long runId, String title, String description, String instructions,
                         String fingerprint, LocalDateTime createTime) {}

    /** 本人分享列表或租户授权队列。matchesDraft 为假时不能借用合并稿的评测。 */
    public record Sharing(Entry candidate, boolean matchesDraft, Long requestId, String state, LocalDateTime requestedAt) {}

    /** 合并仅限两个兼容的待审方法，双方预览均须有效。 */
    public record Merge(@NotNull @Pattern(regexp = HASH) String fingerprint, @Positive long otherId,
                        @NotNull @Pattern(regexp = HASH) String otherFingerprint,
                        @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{1,47}") String code) {}

    /** 审阅人须确认具体的评测批次。拒绝无需评测依据。 */
    public record Decision(@NotNull @Pattern(regexp = HASH) String fingerprint,
                           @NotNull Boolean approve, @Positive Long batchId) {}

    /** 平台采纳需要显式确认通用性、敏感信息及评测结果。 */
    public record AcceptCopy(@NotNull @Pattern(regexp = HASH) String fingerprint,
                             @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{1,47}") String code,
                             @NotNull @AssertTrue Boolean checked) {}

    /** 平台仅看到通用方法、匿名评测计数与本平台处理结果。 */
    public record Copy(Long id, String title, String description, String instructions, String fingerprint,
                       int samples, int basePass, int candidatePass, String state, boolean reviewable,
                       Long skillId, String skillCode, LocalDateTime createTime) {}

    /** 实际引用按发出调用的不同运行去重。未结算用量另列，不能视作零费用。 */
    public record Usage(String ref, long runs, long calls, BigDecimal spent, long unsettled) {}

    /** 同一评测批次一侧的自动通过数、平均耗时与总估算费用。存在未知价格时费用为空。 */
    public record Score(long batchId, String side, int samples, int passed, long averageMs, BigDecimal cost) {}

    /** 以实际固定版本为候选侧，基准侧可不绑定技能。 */
    public record Comparison(long batchId, String baseline, Score base, Score candidate) {}

    /** 同编码的后续改稿标明是否与采纳时完全一致，避免将其他版本的效果归给原方法。 */
    public record Version(String ref, String state, boolean original, Usage usage, Comparison comparison) {}

    /** 技能追溯视图按权限裁剪费用和评测。平台只可查看自己的版本。 */
    public record Trace(Long skillId, String code, String draftHash, String state, boolean unchanged,
                        boolean costVisible, boolean evaluationVisible, List<Version> versions) {}
}
