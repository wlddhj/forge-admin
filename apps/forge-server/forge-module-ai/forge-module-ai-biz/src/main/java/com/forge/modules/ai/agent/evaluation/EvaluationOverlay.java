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
import java.util.Objects;

/** 仅在新请求加载配置时应用租户试点。已启动的运行和审批恢复沿用原快照。 */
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

    /** 传入本次请求独享的配置。全局配置或候选模型变更后不再覆盖，新请求自动使用平台配置。 */
    public void applyTo(AiAgentConfig config) {
        if (!AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode()) || config.getAgentCode() == null) return;
        var definition = catalog.find(config.getAgentCode());
        if (definition == null || definition.evaluationScenario() == null) return;
        var row = batches.selectOne(new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, TenantSkillScope.current(tenants))
                .eq(AiEvaluationBatch::getActiveAgentId, config.getId())
                .eq(AiEvaluationBatch::getPilotState, "ACTIVE")
                .in(AiEvaluationBatch::getFactor, "CONFIG", "MODEL"));
        if (row == null) return;
        var plan = json.readValue(row.getPlanJson(), Plan.class);
        if (!configs.revision(config).equals(plan.revision())) return;
        var choice = plan.start().choice();
        if ("CONFIG".equals(choice.factor())) {
            config.setSystemPrompt(append(config.getSystemPrompt(), choice.guidance()));
        } else {
            var request = new ChatRequest();
            request.setModelId(choice.candidateModel());
            var candidate = models.resolve(request);
            if (candidate == null) return;
            if (definition.preferFastResponse()) candidate = models.forFastResponse(candidate);
            if (!modelStamp(candidate).equals(plan.candidate().model().fingerprint())) return;
            var bindings = (ObjectNode) json.readTree(config.getModelBindings());
            bindings.putObject("decision").put("modelId", choice.candidateModel());
            config.setModelBindings(json.writeValueAsString(bindings));
        }
    }
}
