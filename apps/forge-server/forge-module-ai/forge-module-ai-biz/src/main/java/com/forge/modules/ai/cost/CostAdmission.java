package com.forge.modules.ai.cost;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.entity.AiCostBudget;
import com.forge.modules.ai.entity.AiCostPeriod;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiCostBudgetMapper;
import com.forge.modules.ai.mapper.AiCostPeriodMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/** 入队时只读预检。调度任务的模型在运行时解析，最终准入始终以调用前的原子预留为准。 */
@Component
@RequiredArgsConstructor
public class CostAdmission {
    private final AiCostBudgetMapper budgets;
    private final AiCostPeriodMapper periods;

    /** 供定时窗口记录跳过原因，不占用 BOT 当日次数。 */
    public String rejection(long tenant) {
        return check(tenant, 0L, null);
    }

    /** 仅在新任务和显式重试时调用，不限制状态查询、取消、收尾或已入队任务的幂等返回。 */
    public void requireRoom(long tenant) {
        String reason = rejection(tenant);
        if (reason != null) throw new BusinessException(429, reason);
    }

    /** 评测入队时已知两侧模型，任一侧不能发起一次调用时不创建空批次。 */
    public void requireModel(long tenant, AiModelConfig model) {
        var estimate = estimate(model, model.getMaxTokens());
        String reason = check(tenant, 0L, estimate);
        if (reason == null) reason = check(tenant, model.getId(), estimate);
        if (reason != null) throw new BusinessException(429, reason);
    }

    private String check(long tenant, long model, BigDecimal estimate) {
        var policy = budgets.selectOne(new LambdaQueryWrapper<AiCostBudget>()
                .eq(AiCostBudget::getTenantId, tenant).eq(AiCostBudget::getModelId, model).eq(AiCostBudget::getIsHard, 1));
        if (policy == null) return null;
        var period = periods.selectOne(new LambdaQueryWrapper<AiCostPeriod>().eq(AiCostPeriod::getTenantId, tenant)
                .eq(AiCostPeriod::getModelId, model).eq(AiCostPeriod::getMonthStart, CostLedger.month()));
        return reason(policy, period, estimate);
    }

    /** 未确定模型时只检查已用尽的额度。已知模型但无法预留时按未知费用处理。 */
    static String reason(AiCostBudget policy, AiCostPeriod period, BigDecimal estimate) {
        if (policy == null || policy.getIsHard() != 1) return null;
        String name = policy.getModelId() == 0 ? "租户" : "模型";
        if ((estimate != null && estimate.signum() == 0) || (period != null && period.getUncovered() > 0)) {
            return name + "已启用硬限额，请先补齐模型单价和用量上限并核对未计价账单";
        }
        var used = period == null ? BigDecimal.ZERO : period.getSpent().add(period.getReserved());
        if (estimate == null ? used.compareTo(policy.getAmount()) >= 0 : used.add(estimate).compareTo(policy.getAmount()) > 0) {
            return name + "本月剩余预算不足，无法预留本次调用费用";
        }
        return null;
    }

    static BigDecimal estimate(AiModelConfig model, Integer limit) {
        if (model.getInputPrice() == null || model.getInputPrice().signum() <= 0
                || model.getOutputPrice() == null || model.getOutputPrice().signum() <= 0
                || model.getContextWindow() == null || model.getContextWindow() <= 0 || limit == null || limit <= 0) {
            return BigDecimal.ZERO;
        }
        return model.getInputPrice().multiply(BigDecimal.valueOf(model.getContextWindow()))
                .add(model.getOutputPrice().multiply(BigDecimal.valueOf(limit))).movePointLeft(3);
    }
}
