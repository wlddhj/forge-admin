package com.forge.integration.workflow;

import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.SpringAiLlmClient;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.workflow.service.InstanceDiagnosisAdvice;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

/** 在启动模块组装工作流诊断与 AI 客户端，模型只接收诊断信号。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AiInstanceDiagnosisAdvice implements InstanceDiagnosisAdvice {

    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final int MAX_FRAMES = 512;
    private static final int MAX_LENGTH = 400;

    private final LlmClient llmClient;
    private final AiModelResolver modelResolver;
    private final ObjectMapper objectMapper;

    @Override
    public String suggest(String category, List<DeliverySignal> deliveries) {
        try {
            AiModelConfig model = modelResolver.resolveDefault();
            if (model == null) {
                return "";
            }
            ChatRequest request = new ChatRequest();
            request.setTemperature(0.1);
            request.setMaxTokens(300);
            request.setContent("""
                    你是工作流 Webhook 排查助手。请根据诊断类别和投递结果提供一条下一步建议。
                    只输出 120 字以内的中文纯文本。投递成功时，建议检查接收方的业务处理。
                    证据缺失或事件归属待确认时，建议核对记录并避免归因。
                    诊断类别：%s
                    投递信号（success、httpStatus 和 retries）：%s
                    """.formatted(category, objectMapper.writeValueAsString(deliveries)));

            // 完整响应和时限共同约束模型调用。超时取消订阅，截断或失败的输出走固定建议。
            List<String> frames = llmClient.stream(request, model)
                    .takeUntil(SpringAiLlmClient.DONE_FRAME::equals)
                    .take(MAX_FRAMES)
                    .collectList()
                    .block(TIMEOUT);
            return parseCompletedAdvice(frames);
        } catch (RuntimeException exception) {
            log.warn("流程诊断 AI 建议不可用：{}", exception.getClass().getSimpleName());
            return "";
        }
    }

    private String parseCompletedAdvice(List<String> frames) {
        if (frames == null || frames.isEmpty() || !SpringAiLlmClient.DONE_FRAME.equals(frames.getLast())) {
            return "";
        }
        StringBuilder advice = new StringBuilder();
        for (int i = 0; i < frames.size() - 1; i++) {
            JsonNode frame = objectMapper.readTree(frames.get(i));
            if (frame.path("error").asBoolean()) {
                return "";
            }
            advice.append(frame.path("content").asText(""));
            if (advice.length() > MAX_LENGTH) {
                return "";
            }
        }
        return advice.toString().strip();
    }
}
