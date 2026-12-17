package com.forge.modules.ai.cost;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.cost.Cost.Policy;
import com.forge.modules.ai.dto.cost.Cost.Resolve;
import com.forge.modules.ai.entity.AiCostBudget;
import com.forge.modules.ai.entity.AiCostCall;
import com.forge.modules.ai.entity.AiCostPeriod;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiCostBudgetMapper;
import com.forge.modules.ai.mapper.AiCostCallMapper;
import com.forge.modules.ai.mapper.AiCostPeriodMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/** 模型调用账本。预留、交付传输、结算各自独立提交，不跨网络持锁，也不随调用方事务回滚。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
public class CostLedger {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final AiCostCallMapper calls;
    private final AiCostPeriodMapper periods;
    private final AiCostBudgetMapper budgets;
    private final AiModelConfigMapper models;
    private final CostAttribution attribution;
    private final CostScope scope;

    static LocalDate month() {
        return LocalDate.now(ZONE).withDayOfMonth(1);
    }

    /** 使用发起时的有效单价。按完整输入窗口与本次输出上限预留，先锁租户再锁模型。 */
    public String reserve(long tenant, Origin origin, long modelId, Integer outputLimit) {
        var model = models.selectOne(new LambdaQueryWrapper<AiModelConfig>()
                .select(AiModelConfig::getModelName, AiModelConfig::getInputPrice, AiModelConfig::getOutputPrice,
                        AiModelConfig::getContextWindow, AiModelConfig::getPriceTime, AiModelConfig::getCreateTime)
                .eq(AiModelConfig::getId, modelId));
        if (model == null || modelId <= 0) throw new BusinessException("计费模型不存在");
        var call = new AiCostCall();
        call.setTenantId(tenant);
        attribution.apply(call, origin);
        call.setCallKey(UUID.randomUUID().toString());
        call.setMonthStart(month());
        call.setModelId(modelId);
        call.setModelName(model.getModelName());
        call.setInputPrice(model.getInputPrice());
        call.setOutputPrice(model.getOutputPrice());
        call.setPriceTime(model.getPriceTime() == null ? model.getCreateTime() : model.getPriceTime());
        call.setPriceVersion(DigestUtil.sha256Hex(modelId + "/" + call.getInputPrice() + "/"
                + call.getOutputPrice() + "/" + call.getPriceTime()));
        call.setState("RESERVED");
        call.setUsageType("MISSING");
        call.setReserved(CostAdmission.estimate(model, outputLimit));
        for (var period : lockBoth(call)) {
            var policy = policy(tenant, period.getModelId());
            BigDecimal held = period.getReserved().add(call.getReserved());
            String reason = CostAdmission.reason(policy, period, call.getReserved());
            if (reason != null) throw new BusinessException(429, reason);
            period.setReserved(held);
            if (call.getReserved().signum() == 0) period.setUncovered(period.getUncovered() + 1);
            periods.updateById(period);
        }
        calls.insert(call);
        return call.getCallKey();
    }

    /** 仅预留成功且尚未释放的记录可交付一次。 */
    public void sent(long tenant, String key) {
        int changed = calls.update(null, new LambdaUpdateWrapper<AiCostCall>()
                .eq(AiCostCall::getTenantId, tenant).eq(AiCostCall::getCallKey, key).eq(AiCostCall::getState, "RESERVED")
                .set(AiCostCall::getState, "SENT").set(AiCostCall::getSentTime, LocalDateTime.now(ZONE)));
        if (changed != 1) throw new BusinessException("调用预留已失效");
    }

    /** 实际用量独立于业务成败。取消、超时或缺单价进入待核对，估算只用于展示。 */
    public void finish(long tenant, String key, Long input, Long output, long characters, boolean success, long elapsed) {
        var call = calls.selectOne(new LambdaQueryWrapper<AiCostCall>().eq(AiCostCall::getTenantId, tenant)
                .eq(AiCostCall::getCallKey, key).last("FOR UPDATE"));
        if (call == null) throw new BusinessException("调用账单不存在");
        if ("RESERVED".equals(call.getState())) {
            settle(call, "RELEASED", null);
            return;
        }
        if (!"SENT".equals(call.getState())) return;
        call.setIsSuccess(success ? 1 : 0);
        call.setDurationMs(elapsed);
        boolean actual = input != null && output != null && input > 0 && output >= 0;
        if (actual) {
            call.setInputTokens(input);
            call.setOutputTokens(output);
            call.setUsageType("ACTUAL");
        } else if (characters > 0) {
            call.setUsageType("ESTIMATED");
            call.setOutputTokens((characters + 3) / 4);
        }
        if (actual && priced(call)) {
            settle(call, "SETTLED", cost(call, input, output));
        } else {
            settle(call, "PENDING", null);
        }
    }

    /** 超过半小时仍在途的异常记录允许人工对账，正常回调与人工操作争用同一行锁。 */
    public void resolve(long id, Resolve form) {
        long tenant = scope.current();
        var call = calls.selectOne(new LambdaQueryWrapper<AiCostCall>().eq(AiCostCall::getTenantId, tenant)
                .eq(AiCostCall::getId, id).last("FOR UPDATE"));
        if (call == null) throw new BusinessException(404, "调用账单不存在");
        var now = LocalDateTime.now(ZONE);
        boolean release = "RESERVED".equals(call.getState());
        boolean stale = (release || "SENT".equals(call.getState()))
                && !call.getCreateTime().isAfter(now.minusMinutes(30));
        if (!"PENDING".equals(call.getState()) && !stale) throw new BusinessException(409, "账单状态已变化或仍在执行");
        if (release && form.amount().signum() != 0) throw new BusinessException("未发送的调用只能释放预留");
        call.setResolveBy(UserContext.getCurrentUserId());
        call.setResolveTime(now);
        call.setResolveNote(form.note().trim());
        settle(call, release ? "RELEASED" : "ADJUSTED", release ? null : form.amount());
    }

    private void settle(AiCostCall call, String state, BigDecimal amount) {
        for (var period : lockBoth(call)) {
            if ("PENDING".equals(state)) {
                period.setPendingCount(period.getPendingCount() + 1);
            } else {
                if ("PENDING".equals(call.getState())) period.setPendingCount(period.getPendingCount() - 1);
                period.setReserved(period.getReserved().subtract(call.getReserved()));
                if (call.getReserved().signum() == 0) period.setUncovered(period.getUncovered() - 1);
                if (amount != null) period.setSpent(period.getSpent().add(amount));
            }
            periods.updateById(period);
        }
        if (call.getFinishTime() == null) call.setFinishTime(LocalDateTime.now(ZONE));
        call.setAmount(amount);
        call.setState(state);
        calls.updateById(call);
    }

    /** 预算与新预留串行生效。旧页面提交时不能覆盖他人刚保存的策略。 */
    public void configure(Policy form) {
        long tenant = scope.current();
        if (form.hard() && form.amount() == null) throw new BusinessException("启用硬限额需要设置月预算");
        if (form.modelId() != 0 && !models.exists(new LambdaQueryWrapper<AiModelConfig>().eq(AiModelConfig::getId, form.modelId()))) {
            throw new BusinessException("预算模型不存在");
        }
        lock(tenant, month(), 0);
        var row = policy(tenant, form.modelId());
        if (form.revision() != (row == null ? 0 : row.getRevision())) {
            throw new BusinessException(409, "预算已更新，请刷新后再操作");
        }
        if (row == null) {
            row = new AiCostBudget();
            row.setTenantId(tenant);
            row.setModelId(form.modelId());
        }
        row.setRevision(form.revision() + 1);
        row.setAmount(form.amount());
        row.setWarningPercent(form.warningPercent());
        row.setIsHard(form.hard() ? 1 : 0);
        row.setUpdateBy(UserContext.getCurrentUserId());
        if (row.getId() == null) budgets.insert(row);
        else budgets.updateById(row);
    }

    private AiCostBudget policy(long tenant, long model) {
        return budgets.selectOne(new LambdaQueryWrapper<AiCostBudget>()
                .eq(AiCostBudget::getTenantId, tenant).eq(AiCostBudget::getModelId, model));
    }

    private List<AiCostPeriod> lockBoth(AiCostCall call) {
        return List.of(lock(call.getTenantId(), call.getMonthStart(), 0),
                lock(call.getTenantId(), call.getMonthStart(), call.getModelId()));
    }

    /** 首次并发创建由唯一键裁决，READ COMMITTED 下重读赢家并持锁至本次事务结束。 */
    private AiCostPeriod lock(long tenant, LocalDate month, long model) {
        var query = new LambdaQueryWrapper<AiCostPeriod>().eq(AiCostPeriod::getTenantId, tenant)
                .eq(AiCostPeriod::getMonthStart, month).eq(AiCostPeriod::getModelId, model).last("FOR UPDATE");
        var row = periods.selectOne(query);
        if (row != null) return row;
        row = new AiCostPeriod();
        row.setTenantId(tenant);
        row.setModelId(model);
        row.setMonthStart(month);
        row.setSpent(BigDecimal.ZERO);
        row.setReserved(BigDecimal.ZERO);
        row.setUncovered(0);
        row.setPendingCount(0);
        try {
            periods.insert(row);
            return row;
        } catch (DuplicateKeyException concurrent) {
            var winner = periods.selectOne(query);
            if (winner == null) throw concurrent;
            return winner;
        }
    }

    private static boolean priced(AiCostCall call) {
        return call.getInputPrice() != null && call.getInputPrice().signum() > 0
                && call.getOutputPrice() != null && call.getOutputPrice().signum() > 0;
    }

    private static BigDecimal cost(AiCostCall call, long input, long output) {
        return call.getInputPrice().multiply(BigDecimal.valueOf(input))
                .add(call.getOutputPrice().multiply(BigDecimal.valueOf(output))).movePointLeft(3);
    }
}
