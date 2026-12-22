package com.forge.modules.workflow.service;

import com.aizuda.bpm.engine.core.enums.FlowState;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.SecurityUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.WorkflowProcessFinderRow;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent.Facts;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent.Ranking;
import com.forge.modules.workflow.mapper.WfProcessExtMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 在发起人的可用部署中查找，查询和选中都不读表单内容、不发起实例，也不在模型等待期间持有事务。 */
@Service
@RequiredArgsConstructor
public class WfProcessFinderService {
    private static final int MAX_NAMES = 48;
    private static final int MAX_CHOICES = 40;
    private final TenantProperties tenants;
    private final WfProcessExtMapper processes;
    private final ObjectMapper mapper;
    private final WorkflowProcessFinderAgent agent;
    private final ObjectProvider<AgentRuntime> runtimes;

    /** 说明长度与智能填表一致，禁止客户端指定租户、发起人或候选名称。 */
    public record Request(@NotBlank @Size(max = 2000) String text) {}

    /** 打开发起页前或返回重选时，只传待复核的部署编号。 */
    public record Check(@NotNull @Size(min = 1, max = MAX_CHOICES)
                        List<@NotNull @Pattern(regexp = "[0-9]{1,19}") String> ids) {}

    /** 供本人区分同名流程。编号保持字符串精度，描述最多 240 字，只供页面核对。 */
    public record Candidate(String id, String key, String name, Integer version, String description) {}

    /** 原文留在浏览器。仅经过业务 Agent 执行且有运行记录时返回 runId。 */
    public record Results(List<Candidate> candidates, Long runId, String message) {}

    /** 全名和标识直接命中不调用模型。语义查找按名称分组，同名的不同部署必须留给申请人选。 */
    public Results find(Request request) {
        var caller = caller();
        var available = load(caller, null);
        if (available.isEmpty()) return empty(null, "当前没有可发起的流程。");
        String text = request.text().strip();
        var exact = available.values().stream()
                .filter(c -> c.name().equalsIgnoreCase(text) || c.key().equalsIgnoreCase(text)).toList();
        if (exact.size() > MAX_CHOICES) return tooMany(null);
        if (!exact.isEmpty()) return new Results(exact, null, "已按完整名称或标识匹配，未调用模型。");

        var names = available.values().stream().map(Candidate::name).distinct().toList();
        var keywords = keywords(text, names);
        // 大目录先在全部有权名称中筛选，不能按管理列表页码或数据库的前若干行截断。
        boolean narrowed = names.size() > MAX_NAMES;
        if (narrowed && (keywords.isEmpty() || keywords.size() > MAX_NAMES)) {
            return empty(null, "可选流程较多，请补充流程名称中的关键词或输入完整标识。");
        }
        var pool = narrowed ? keywords : names;
        var outcome = rank(caller, text, pool);
        var ranking = outcome != null && outcome.status() == AgentOutcome.Status.SUCCEEDED ? outcome.value() : null;
        Long runId = outcome == null ? null : outcome.runId();
        List<String> matches;
        String message;
        if (ranking != null && ranking.valid(pool.size())) {
            matches = ranking.slots().stream().map(slot -> pool.get(slot - 1)).toList();
            if (matches.isEmpty()) return empty(runId, "没有匹配的流程，请换一种说法或返回列表。");
            message = narrowed ? "已先按关键词缩小范围，再由 AI 推荐。" : "AI 推荐，请核对流程用途。";
        } else {
            // 停用、超时、预算不足或非法输出时，本地匹配仍只使用本人可发起的流程。
            matches = keywords.stream().limit(5).toList();
            if (matches.isEmpty()) return empty(runId, "AI 暂未给出结果，按名称也没有匹配。请修改说明或返回列表。");
            message = "AI 暂未给出结果，以下仅按名称关键词匹配。";
        }
        // 永远先在原始列表还原序号，再复核对应部署。不能将旧序号应用到新列表或替用户换成新部署。
        var matched = matches.stream().flatMap(name -> available.values().stream().filter(c -> name.equals(c.name()))).toList();
        if (matched.size() > MAX_CHOICES) return tooMany(runId);
        var current = load(caller, matched.stream().map(Candidate::id).toList());
        var choices = matched.stream().filter(c -> c.equals(current.get(c.id()))).toList();
        if (choices.isEmpty()) return empty(runId, "流程或发起权限已变化，请重新查找。");
        return new Results(choices, runId, message);
    }

    /** 独立核验浏览器指定的编号。无权、已挂起、已替换与不存在均不返回，不触发模型。 */
    public List<Candidate> check(Check check) {
        var current = load(caller(), check.ids());
        return check.ids().stream().distinct().map(current::get).filter(Objects::nonNull).toList();
    }

    private AgentOutcome<Ranking> rank(Caller caller, String text, List<String> pool) {
        var runtime = runtimes.getIfAvailable();
        if (runtime == null) return null;
        Runnable recheck = () -> {
            var names = load(caller, null).values().stream().map(Candidate::name).collect(Collectors.toSet());
            if (!names.containsAll(pool)) throw new BusinessException(409, "可发起流程已变化，请重新查找");
        };
        try {
            return runtime.runOn(agent, caller.userId().toString(), () -> new Facts(text, pool, recheck));
        } catch (BusinessException unavailable) {
            // 停用或没有可用模型时运行可能尚未创建。外层仍重新鉴权，不向浏览器转发异常文本。
            return null;
        }
    }

    private record Caller(long tenant, Long userId) {}

    private Caller caller() {
        var userId = SecurityUtils.getCurrentUserId();
        if (userId == null) throw new BusinessException(401, "未获取到当前用户信息");
        if (!Boolean.TRUE.equals(tenants.getEnable())) return new Caller(1L, userId);
        Long tenant = TenantContextHolder.getTenantId();
        if (tenant == null || TenantContextHolder.isIgnore()) throw new BusinessException(403, "请先选择业务租户");
        return new Caller(tenant, userId);
    }

    private Map<String, Candidate> load(Caller expected, List<String> ids) {
        if (!expected.equals(caller())) throw new BusinessException(403, "操作身份已变化，请重新查找");
        if (ids != null && ids.isEmpty()) return Map.of();
        var rows = processes.selectForFinder(expected.tenant(), String.valueOf(expected.tenant()),
                FlowState.active.getValue(), WorkflowPermissionSupport.hasAuthority("workflow:form:query"), ids);
        var available = new LinkedHashMap<String, Candidate>();
        for (WorkflowProcessFinderRow row : rows) {
            if (row.name() == null || row.name().isBlank() || !WorkflowPermissionSupport.allowsStart(
                    row.id(), row.useScope(), expected.userId(), row::useScopeUsers, mapper)) continue;
            String id = row.id().toString();
            available.put(id, new Candidate(id, row.processKey(), row.name(), row.version(), row.description()));
        }
        return available;
    }

    private static Results empty(Long runId, String message) {
        return new Results(List.of(), runId, message);
    }

    private static Results tooMany(Long runId) {
        return empty(runId, "同名或相近流程过多，请输入完整流程标识。");
    }

    /** 本地兜底只看名称与说明共有的连续双字，排除通用词。完整名称出现在说明中的优先。 */
    private static List<String> keywords(String text, List<String> names) {
        String query = text.toLowerCase(Locale.ROOT);
        var scores = new LinkedHashMap<String, Integer>();
        var generic = Set.of("流程", "申请", "审批");
        for (String name : names) {
            String label = name.toLowerCase(Locale.ROOT);
            int score = 0;
            for (int i = 0; i + 1 < label.length(); i++) {
                String word = label.substring(i, i + 2);
                if (!generic.contains(word) && query.contains(word)) score++;
            }
            if (score > 0) scores.put(name, query.contains(label) ? score + 100 : score);
        }
        return scores.entrySet().stream().sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                .map(Map.Entry::getKey).toList();
    }
}
