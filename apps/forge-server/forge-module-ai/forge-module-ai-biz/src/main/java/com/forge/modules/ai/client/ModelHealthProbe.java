package com.forge.modules.ai.client;

import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.enums.AiModelTypes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 模型可用性探测：向目标模型发送 max_tokens=1 的最小请求，2xx 即可用
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelHealthProbe {

    private final OpenAiChatModelFactory modelFactory;
    private final CostMeter meter;

    /**
     * 探测模型配置是否可用（密钥为空/端点无效/超时/401 均判不可用）
     */
    public boolean probe(AiModelConfig config) {
        if (!AiModelTypes.supportsChat(config.getModelType())) {
            return false;
        }
        if (!StringUtils.hasText(config.getApiEndpoint()) || !StringUtils.hasText(config.getApiKey())) {
            log.info("模型 {} 未配置端点或密钥，判定不可用", config.getModelName());
            return false;
        }
        CostMeter.Ticket ticket = null;
        Usage usage = null;
        boolean success = false;
        try {
            OpenAiChatModel chatModel = modelFactory.get(config);
            Prompt prompt = new Prompt(
                    List.of(new UserMessage("ping")),
                    OpenAiChatOptions.builder()
                            .model(config.getModelCode())
                            .maxTokens(1)
                            .build());
            var request = new ChatRequest();
            request.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), 0L, "PROBE", null, null, null, null, List.of()));
            ticket = meter.start(request, config, 1, () -> false);
            var reply = chatModel.call(prompt);
            if (reply != null && reply.getMetadata() != null) usage = reply.getMetadata().getUsage();
            success = true;
            return true;
        } catch (BusinessException denied) {
            throw denied;
        } catch (Exception e) {
            log.info("模型 {} 探测不可用: {}", config.getModelName(), e.getMessage());
            return false;
        } finally {
            if (ticket != null) meter.finish(ticket, usage == null ? null : usage.getPromptTokens(),
                    usage == null ? null : usage.getCompletionTokens(), 0, success);
        }
    }
}
