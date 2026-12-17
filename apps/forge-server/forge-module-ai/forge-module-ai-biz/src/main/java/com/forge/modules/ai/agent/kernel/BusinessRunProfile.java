package com.forge.modules.ai.agent.kernel;

import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay.Observation;
import com.forge.modules.ai.api.agent.AgentDefinition;

import java.util.Objects;

/** 记录本轮实际使用的代码和管理员提示版本及阶段预算。试点归属校验器仅驻留内存。 */
record BusinessRunProfile(String phase, String requiredPromptVersion, String adminPromptVersion,
                          int timeoutSeconds, Integer maxOutputTokens, AgentDefinition.DecisionProtocol decisionProtocol,
                          @JsonIgnore Observation observation) {

    static BusinessRunProfile of(AgentDefinition.Phase phase, String required, String admin, String userTemplate,
                                 int timeout, Observation observation) {
        return new BusinessRunProfile(phase.code(), DigestUtil.sha256Hex(required),
                DigestUtil.sha256Hex(DigestUtil.sha256Hex(admin) + DigestUtil.sha256Hex(Objects.toString(userTemplate, ""))),
                timeout, phase.maxOutputTokens(), phase.protocol(), observation);
    }
}
