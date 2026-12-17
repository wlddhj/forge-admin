package com.forge.modules.ai.cost;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.dto.cost.Cost.Bills;
import com.forge.modules.ai.dto.cost.Cost.Board;
import com.forge.modules.ai.dto.cost.Cost.Filter;
import com.forge.modules.ai.dto.cost.Cost.Summary;
import com.forge.modules.ai.entity.AiCostBudget;
import com.forge.modules.ai.entity.AiCostPeriod;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiCostBudgetMapper;
import com.forge.modules.ai.mapper.AiCostCallMapper;
import com.forge.modules.ai.mapper.AiCostPeriodMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 单月明细与合计共用数据库快照，避免分页和统计之间插入新调用。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, rollbackFor = Exception.class)
public class CostReports {
    private final CostScope scope;
    private final AiCostCallMapper calls;
    private final AiCostBudgetMapper budgets;
    private final AiCostPeriodMapper periods;
    private final AiModelConfigMapper models;

    /** 个人入口强制登录人，不接受请求中的其他执行身份。 */
    public Bills mine(Filter filter) {
        return bills(scope.current(), UserContext.getCurrentUserId(), filter);
    }

    /** 当前租户管理入口，可筛选系统身份 0。 */
    public Bills tenant(Filter filter) {
        return bills(scope.current(), null, filter);
    }

    private Bills bills(long tenant, Long owner, Filter filter) {
        if (filter.month().getDayOfMonth() != 1) throw new BusinessException("账期请使用当月第一日");
        var total = calls.summary(tenant, owner, filter);
        var rows = calls.details(tenant, owner, filter, (filter.pageNum() - 1) * filter.pageSize());
        return new Bills(rows, total);
    }

    /** 即使误授平台按钮也必须验证平台账号类型。 */
    public List<Summary> platform(LocalDate month, long after) {
        var user = UserContext.get();
        if (user == null || !user.isPlatformAdmin()) throw new BusinessException(403, "仅平台管理员可看跨租户汇总");
        return calls.platform(month.withDayOfMonth(1), Math.max(0L, after));
    }

    /** 所有可配置模型和当月已经发生费用的停用或删除模型。只查模型名称和两项价格。 */
    public List<Board> board() {
        long tenant = scope.current();
        var policies = budgets.selectList(new LambdaQueryWrapper<AiCostBudget>().eq(AiCostBudget::getTenantId, tenant))
                .stream().collect(Collectors.toMap(AiCostBudget::getModelId, Function.identity()));
        var totals = periods.selectList(new LambdaQueryWrapper<AiCostPeriod>().eq(AiCostPeriod::getTenantId, tenant)
                .eq(AiCostPeriod::getMonthStart, CostLedger.month())).stream()
                .collect(Collectors.toMap(AiCostPeriod::getModelId, Function.identity()));
        var names = new TreeMap<Long, AiModelConfig>();
        names.put(0L, null);
        totals.keySet().forEach(id -> names.put(id, null));
        models.selectList(new LambdaQueryWrapper<AiModelConfig>().select(AiModelConfig::getId,
                AiModelConfig::getModelName, AiModelConfig::getInputPrice, AiModelConfig::getOutputPrice))
                .forEach(model -> names.put(model.getId(), model));
        return names.entrySet().stream().map(e -> row(e.getKey(), e.getValue(), totals.get(e.getKey()),
                policies.get(e.getKey()))).toList();
    }

    private Board row(long id, AiModelConfig model, AiCostPeriod period, AiCostBudget policy) {
        var spent = period == null ? BigDecimal.ZERO : period.getSpent();
        var reserved = period == null ? BigDecimal.ZERO : period.getReserved();
        int warning = policy == null ? 80 : policy.getWarningPercent();
        var amount = policy == null ? null : policy.getAmount();
        boolean reached = amount != null && spent.add(reserved).compareTo(amount.multiply(BigDecimal.valueOf(warning, 2))) >= 0;
        return new Board(id, id == 0 ? "租户总预算" : model == null ? "已删除模型 #" + id : model.getModelName(),
                model == null ? null : model.getInputPrice(), model == null ? null : model.getOutputPrice(),
                amount, warning, policy != null && policy.getIsHard() == 1, policy == null ? 0 : policy.getRevision(),
                spent, reserved, period == null ? 0 : period.getPendingCount(), period == null ? 0 : period.getUncovered(), reached);
    }
}
