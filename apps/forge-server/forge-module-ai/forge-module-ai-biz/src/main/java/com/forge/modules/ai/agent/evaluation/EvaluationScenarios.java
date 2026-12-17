package com.forge.modules.ai.agent.evaluation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.dto.agent.Evaluation.Target;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 场景随已部署的业务 Agent 注册。历史名称只依赖声明，新建和运行还须核对当前启用状态。 */
@Component
public class EvaluationScenarios {
    private final AiAgentConfigMapper agents;
    private final Map<String, EvaluationScenario> byAgent = new HashMap<>();
    private final Map<String, EvaluationScenario> byCode = new HashMap<>();

    /** 相同场景可以有多个目标，但各目标须给出一致的模板和名称，防止按加载顺序覆盖。 */
    public EvaluationScenarios(AgentCatalog catalog, AiAgentConfigMapper agents) {
        this.agents = agents;
        for (var definition : catalog.definitions()) {
            var scene = definition.evaluationScenario();
            if (scene == null) continue;
            var existing = byCode.putIfAbsent(scene.code(), scene);
            if (existing != null && !existing.equals(scene)) {
                throw new IllegalArgumentException("重复且不一致的评测场景 " + scene.code());
            }
            byAgent.put(definition.spec().code(), scene);
        }
    }

    /** 读取场景的固定协议，查询历史版本时允许对应 Agent 已停用。 */
    public EvaluationScenario definition(String code) { return byCode.get(code); }

    /** 无定义或未声明评测能力的 Agent 不得作为评测目标。 */
    public boolean matches(String agentCode, String scenario) {
        var scene = byAgent.get(agentCode);
        return scene != null && scene.code().equals(scenario);
    }

    /** 停用不影响历史名称。若整个业务模块已卸载，保留原有场景编码。 */
    public String name(String code) {
        var scene = byCode.get(code);
        return scene == null ? code : scene.name();
    }

    /** 仅返回有可用目标的公开合成模板，不下发模型、技能、管理员提示词或租户样本。 */
    public List<EvaluationScenario> available() {
        return targets().stream().map(target -> byCode.get(target.scenario())).distinct()
                .sorted(Comparator.comparingInt(EvaluationScenario::order).thenComparing(EvaluationScenario::code))
                .toList();
    }

    /** 与发起评测共用目标筛选，每次重新读状态，停用后无需刷新字典缓存。 */
    public List<Target> targets() {
        if (byAgent.isEmpty()) return List.of();
        return agents.selectList(new LambdaQueryWrapper<AiAgentConfig>()
                        .select(AiAgentConfig::getId, AiAgentConfig::getAgentCode, AiAgentConfig::getAgentName)
                        .eq(AiAgentConfig::getStatus, 1).eq(AiAgentConfig::getExecutionMode, AiAgentConfig.MODE_BUSINESS)
                        .in(AiAgentConfig::getAgentCode, byAgent.keySet()).orderByAsc(AiAgentConfig::getId))
                .stream().filter(a -> byAgent.containsKey(a.getAgentCode()))
                .map(a -> new Target(a.getId(), a.getAgentName(), byAgent.get(a.getAgentCode()).code())).toList();
    }
}
