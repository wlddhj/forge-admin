package com.forge.modules.ai.agent.evaluation;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.ai.service.AiModelResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 仅在新请求加载配置时应用租户正式版与试点。已启动的运行和审批恢复沿用原快照。 */
@Component
@RequiredArgsConstructor
public class EvaluationOverlay {
    private final AiEvaluationBatchMapper batches;
    private final AiAgentConfigService configs;
    private final TenantProperties tenants;
    private final AiModelResolver models;
    private final ObjectMapper json;
    private final AgentCatalog catalog;

    /** 摘要只含推理和计费参数，不持久化模型密钥或服务地址原文。 */
    public String modelStamp(AiModelConfig model) {
        return DigestUtil.sha256Hex(json.writeValueAsString(Arrays.asList(model.getId(), model.getModelCode(),
                model.getModelType(), model.getProvider(), model.getApiEndpoint(), model.getThinkingDisabled(),
                model.getReasoningEffort(), model.getTemperature(), models.outputTokenLimit(model),
                model.getInputPrice(), model.getOutputPrice(), model.getContextWindow())));
    }

    /** 评测与正式试点使用相同的附加指导，业务定义的强制约束仍由运行时最后装入。 */
    public static String append(String original, String guidance) {
        return Objects.toString(original, "") + "\n" + guidance;
    }

    /** 仅随本次请求传递。用即将执行的决策模型与显式绑定核验归属，空结果不计入任何试点。 */
    @FunctionalInterface
    public interface Observation {
        Long match(AiModelConfig decision, Optional<List<String>> bindings);
    }

    /**
     * 在请求副本上先应用本租户各因素的正式版，最后应用唯一的试点。技能由运行时读取真实绑定。
     * 配置修订或模型参数变化时沿用前一层，避免回落请求被算作试点。返回值仅供新业务运行使用。
     */
    public Observation applyTo(AiAgentConfig config) {
        if (!AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode()) || config.getAgentCode() == null) return null;
        var definition = catalog.find(config.getAgentCode());
        if (definition == null || definition.evaluationScenario() == null) return null;
        var rows = batches.selectList(new LambdaQueryWrapper<AiEvaluationBatch>()
                .select(AiEvaluationBatch::getId, AiEvaluationBatch::getPilotState, AiEvaluationBatch::getPlanJson,
                        AiEvaluationBatch::getReleaseGuidance)
                .eq(AiEvaluationBatch::getTenantId, TenantSkillScope.current(tenants))
                .eq(AiEvaluationBatch::getAgentId, config.getId())
                .and(q -> q.eq(AiEvaluationBatch::getReleasedAgentId, config.getId())
                        .eq(AiEvaluationBatch::getPilotState, "RELEASED")
                        .in(AiEvaluationBatch::getFactor, "CONFIG", "MODEL")
                        .or(a -> a.eq(AiEvaluationBatch::getActiveAgentId, config.getId())
                                .eq(AiEvaluationBatch::getPilotState, "ACTIVE"))));
        if (rows.isEmpty()) return null;
        String revision = configs.revision(config);
        AiEvaluationBatch active = null;
        for (var row : rows) {
            if ("ACTIVE".equals(row.getPilotState())) {
                active = row;
                continue;
            }
            var plan = json.readValue(row.getPlanJson(), Plan.class);
            if (revision.equals(plan.revision())) apply(config, plan, row.getReleaseGuidance(), definition.preferFastResponse());
        }
        if (active == null) return null;
        var plan = json.readValue(active.getPlanJson(), Plan.class);
        if (!revision.equals(plan.revision())
                || !apply(config, plan, plan.start().choice().guidance(), definition.preferFastResponse())) return null;

        // 显式空绑定与继承平台默认含义不同。运行创建前如果已被人工改绑，不能再归入候选。
        boolean inherited = !"SKILL".equals(plan.start().choice().factor()) && plan.inherited();
        var expected = inherited ? Optional.<List<String>>empty() : Optional.of(plan.candidate().skills());
        var batchId = active.getId();
        return (model, bindings) -> model != null && expected.equals(bindings)
                && modelStamp(model).equals(plan.candidate().model().fingerprint()) ? batchId : null;
    }

    private boolean apply(AiAgentConfig config, Plan plan, String guidance, boolean fast) {
        var choice = plan.start().choice();
        if ("SKILL".equals(choice.factor())) return true;
        if ("CONFIG".equals(choice.factor())) {
            config.setSystemPrompt(append(config.getSystemPrompt(), guidance));
            return true;
        }
        var request = new ChatRequest();
        request.setModelId(choice.candidateModel());
        var candidate = models.resolve(request);
        if (candidate == null) return false;
        if (fast) candidate = models.forFastResponse(candidate);
        if (!modelStamp(candidate).equals(plan.candidate().model().fingerprint())) return false;
        var bindings = (ObjectNode) json.readTree(config.getModelBindings());
        bindings.putObject("decision").put("modelId", choice.candidateModel());
        config.setModelBindings(json.writeValueAsString(bindings));
        return true;
    }
}
