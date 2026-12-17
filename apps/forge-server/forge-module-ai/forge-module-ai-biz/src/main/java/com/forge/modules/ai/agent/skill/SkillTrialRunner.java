package com.forge.modules.ai.agent.skill;

import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.AgentSkillsResponse.Skill;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.entity.AiSkill;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiUsageRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** 固定虚构样例的模型对照。直接调用选定的文本模型，不创建 Agent、不注册工具、不读取真实业务数据。 */
@Component
@RequiredArgsConstructor
public class SkillTrialRunner {
    private final LlmClient llm;
    private final AiModelResolver models;
    private final AiUsageRecorder usage;
    private final ObjectMapper json;
    private static final List<String> INPUTS = List.of(
            "上周末有 12 件采购流程待办，本周末有 9 件，2 件等待财务确认。新增与办结量未知。请汇报变化和下一步。",
            "虚构流程 A 的回调日志显示一次超时，随后重试的结果缺失。查询工具无权限，能否断言回调最终失败？请建议核验步骤。");

    /** 基准使用最近可用的发布版，首次发布时使用无技能对照。四次调用共用同一份模型配置。 */
    public SkillDtos.Trial compare(AiSkill draft, AiSkillVersion previous, long userId) {
        var model = models.resolveDefault();
        if (model == null) throw new BusinessException("没有可用的默认文本模型");
        model = models.withOutputTokenLimit(models.forFastResponse(model), 512);
        var baseline = previous == null ? null : AgentSkillCatalog.published(previous);
        var candidate = new Skill(null, draft.getSkillName(), draft.getDescription(), draft.getInstructions());
        String modelLabel = model.getModelName() + " (#" + model.getId() + ")";
        return new SkillDtos.Trial(draft.getContentHash(), modelLabel,
                baseline == null ? null : baseline.ref(), evaluate(baseline, model, userId),
                evaluate(candidate, model, userId), List.of());
    }

    private List<SkillDtos.Sample> evaluate(Skill skill, AiModelConfig model, long userId) {
        var results = new ArrayList<SkillDtos.Sample>();
        for (String input : INPUTS) {
            var message = new ChatRequest.MessageItem();
            message.setRole("system");
            String guidance = skill == null ? "" : AgentSkillCatalog.render(List.of(skill));
            message.setContent(guidance + "仅处理虚构材料，不调用工具。只输出含 summary 和 next 两个非空字符串的 JSON 对象。");
            var request = new ChatRequest();
            request.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), userId, "TRIAL", null, null, null, null,
                    skill == null || skill.ref() == null ? List.of() : List.of(skill.ref())));
            request.setMessages(List.of(message));
            request.setContent(input);
            request.setTemperature(0.0);
            request.setJsonObjectOutput(true);
            var start = System.nanoTime();
            var answer = llm.chatForDecision(request, model, null, null, Duration.ofSeconds(12));
            int millis = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            boolean success = Boolean.TRUE.equals(answer.getSuccess());
            usage.record(userId, model.getId(), success, Objects.requireNonNullElse(answer.getInputTokens(), 0),
                    Objects.requireNonNullElse(answer.getOutputTokens(), 0), millis);
            if (!success) throw new BusinessException("试跑模型调用失败，请检查模型配置或稍后重试");
            String output = Objects.toString(answer.getContent(), "");
            boolean valid = false;
            try {
                // 拒绝重复字段、第二个对象和 JSON 后的附加文本，避免仅检查首个有效片段。
                var node = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(output);
                valid = node.isObject() && node.size() == 2 && node.path("summary").isTextual()
                        && !node.path("summary").asText().isBlank() && node.path("next").isTextual()
                        && !node.path("next").asText().isBlank();
            } catch (RuntimeException malformed) {
                // 保留结构未通过的样本供人工核对，解析错误原文不得进入应用日志。
            }
            results.add(new SkillDtos.Sample("样例 " + (results.size() + 1), input,
                    output.substring(0, Math.min(output.length(), 1200)), valid,
                    answer.getInputTokens(), answer.getOutputTokens(), millis));
        }
        return List.copyOf(results);
    }
}
