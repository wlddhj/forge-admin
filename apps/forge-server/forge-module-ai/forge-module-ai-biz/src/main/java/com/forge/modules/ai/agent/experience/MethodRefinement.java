package com.forge.modules.ai.agent.experience;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.api.model.AiTextRequest;
import com.forge.modules.ai.api.model.AiTextResult;
import com.forge.modules.ai.api.model.AiTextRuntime;
import com.forge.modules.ai.entity.AiExperience;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/** 可选提炼只允许模型根据白名单摘要选择一道复核步骤，任何自由文本都不能成为经验。 */
@Component
@RequiredArgsConstructor
public class MethodRefinement {
    private final AiTextRuntime runtime;

    private enum Check {
        EVIDENCE("将结论逐项对应到依据，区分已核实事实与待证假设。"),
        EXCEPTION("用一个反例复查适用边界，列出不能沿用这套步骤的情形。"),
        DELIVERY("按完成标准逐项验收，给出未完成事项的核对顺序。");

        private final String step;

        Check(String step) {
            this.step = step;
        }
    }

    private record Suggestion(String check) {}

    /** 入参只能来自本地提炼，出站载荷没有会话、运行号、个人偏好或工具信息。 */
    AiExperience suggest(AiExperience source) {
        String rules = """
                根据通用方法摘要，选择最需要补充的一项复核。
                EVIDENCE 核对证据，EXCEPTION 检查反例和边界，DELIVERY 验收完成标准。
                只输出包含一个 check 字符串字段的 JSON 对象，值必须是上述三个代码之一。
                """;
        var answer = runtime.generate(new AiTextRequest("ai.experience.assist", null, rules,
                source.getDescription() + "\n" + source.getInstructions(), 0.1, Duration.ofSeconds(20), true, List.of()));
        if (answer.status() == AiTextResult.Status.SUCCESS) {
            try {
                return append(source, Check.valueOf(AgentJson.readResult(answer.content(), Suggestion.class).check()));
            } catch (RuntimeException ignored) {
                // 输出无效时保留本地预览，不回显或记录模型原文。
            }
        }
        throw new BusinessException("AI 未返回有效复核建议，可继续使用本地提炼结果");
    }

    /** 每次确认和对外授权均从白名单重建，禁止把库中被改写的文本直接用于跨范围分享。 */
    static AiExperience rebuild(AiExperience source, String fingerprint) {
        if (source.getFingerprint().equals(fingerprint)) return source;
        for (var check : Check.values()) {
            var body = body(source, check);
            if (AgentSkillCatalog.fingerprint(ExperienceExtractor.sourceKey(source), source.getTitle(),
                    source.getDescription(), body).equals(fingerprint)) return append(source, check);
        }
        throw ExperienceService.conflict();
    }

    private static AiExperience append(AiExperience source, Check check) {
        source.setInstructions(body(source, check));
        source.setFingerprint(ExperienceExtractor.fingerprint(source));
        return source;
    }

    private static String body(AiExperience source, Check check) {
        return source.getInstructions() + "\n" + (source.getInstructions().lines().count() + 1) + ". " + check.step;
    }
}
