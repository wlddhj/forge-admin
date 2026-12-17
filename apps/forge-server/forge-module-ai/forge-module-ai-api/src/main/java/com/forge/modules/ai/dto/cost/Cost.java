package com.forge.modules.ai.dto.cost;

import com.forge.modules.ai.entity.AiCostCall;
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
import java.time.LocalDate;
import java.util.List;

/** 成本中心契约。金额为人民币元，查询范围及执行人由服务端限定。 */
public final class Cost {
    private Cost() {}

    /** 服务端生成的调用归属。跨线程只传编号与固定技能版本，禁止从 HTTP 请求反序列化。 */
    public record Origin(Long tenantId, Long userId, String source, Long agentId, Long runId,
                         Long taskId, Long batchId, List<String> skills) {
        public Origin {
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
    }

    /** 每月自动沿用。modelId 为 0 时控制租户总额，amount 为空取消限额，首次保存 revision 为 0。 */
    public record Policy(@NotNull @Min(0) Long modelId, @DecimalMin("0.01") @Digits(integer = 11, fraction = 2) BigDecimal amount,
                         @NotNull @Min(1) @Max(100) Integer warningPercent, @NotNull Boolean hard,
                         @NotNull @Min(0) Integer revision) {}

    /** 人工核对只接受最终实付金额及依据，未发出请求只能释放。 */
    public record Resolve(@NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 9) BigDecimal amount,
                          @NotBlank @Size(max = 300) String note) {}

    /** 单月账单查询。每个技能版本精确匹配标签，不拆成多行。 */
    public record Filter(@NotNull LocalDate month, @Min(1) @Max(1000000) int pageNum, @Min(1) @Max(1000) int pageSize,
                         @Positive Long modelId, @Positive Long agentId, @Positive Long botId, @Positive Long batchId,
                         @Positive Long runId, @Positive Long taskId, @Positive Long jobId, @Min(0) Long userId,
                         @Pattern(regexp = "[^|]{1,160}") String skill, @Size(max = 24) String source,
                         @Size(max = 16) String state, @Size(max = 16) String usageType, Boolean unpriced) {}

    /** 明细和统计复用同一筛选范围，actualCalls 仅计算交给传输层的调用。 */
    public record Summary(long tenantId, long total, long actualCalls, long inputTokens, long outputTokens,
                          long estimated, long missing, BigDecimal spent, BigDecimal held, long pending, long unpriced) {}

    /** 同一单月、同一数据权限内的分页与合计。 */
    public record Bills(List<AiCostCall> records, Summary summary) {}

    /** 当前月预算。预警使用已结算和仍占用的预留之和，uncovered 代表无法确定预留上限的笔数。 */
    public record Board(long modelId, String modelName, BigDecimal inputPrice, BigDecimal outputPrice,
                        BigDecimal amount, int warningPercent, boolean hard, int revision, BigDecimal spent,
                        BigDecimal reserved, int pendingCount, int uncovered, boolean warning) {}
}
