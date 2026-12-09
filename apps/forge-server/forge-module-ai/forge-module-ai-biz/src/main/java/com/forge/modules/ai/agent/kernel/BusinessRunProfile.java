package com.forge.modules.ai.agent.kernel;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.modules.ai.api.agent.AgentDefinition;

import java.util.Objects;

/** 记录本轮实际使用的代码和管理员提示版本及阶段预算。正文和业务参数只在进程中传递。 */
record BusinessRunProfile(String phase, String requiredPromptVersion, String adminPromptVersion,
                          int timeoutSeconds, Integer maxOutputTokens, AgentDefinition.DecisionProtocol decisionProtocol) {

    static BusinessRunProfile of(AgentDefinition.Phase phase, String required, String admin, String userTemplate, int timeout) {
        return new BusinessRunProfile(phase.code(), DigestUtil.sha256Hex(required),
                DigestUtil.sha256Hex(DigestUtil.sha256Hex(admin) + DigestUtil.sha256Hex(Objects.toString(userTemplate, ""))),
                timeout, phase.maxOutputTokens(), phase.protocol());
    }
}
