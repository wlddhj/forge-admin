package com.forge.integration.workflow;

import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.workflow.service.InstanceDiagnosisAdvice.DeliverySignal;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 验证 AI 建议只消费投递信号，并在模型不可用或响应不完整时回退。 */
class AiInstanceDiagnosisAdviceTest {

    private final LlmClient client = mock(LlmClient.class);
    private final AiModelResolver resolver = mock(AiModelResolver.class);
    private final AiModelConfig model = new AiModelConfig();
    private final AiInstanceDiagnosisAdvice advice = new AiInstanceDiagnosisAdvice(client, resolver, new ObjectMapper());

    @Test
    void acceptsCompletedContentAndSendsOnlySignals() {
        when(resolver.resolveDefault()).thenReturn(model);
        when(client.stream(any(), eq(model))).thenReturn(Flux.just(
                "{\"reasoning\":\"处理过程\"}", "{\"content\":\"核对接收方日志。\"}", "[DONE]"));

        assertEquals("核对接收方日志。", advice.suggest("已有终态投递记录",
                List.of(new DeliverySignal(false, 503, 2))));
        ArgumentCaptor<ChatRequest> request = ArgumentCaptor.forClass(ChatRequest.class);
        verify(client).stream(request.capture(), eq(model));
        assertTrue(request.getValue().getContent().contains("\"httpStatus\":503"));
    }

    @Test
    void fallsBackOnTimeoutOrUnfinishedResponse() {
        when(resolver.resolveDefault()).thenReturn(model);
        when(client.stream(any(), eq(model)))
                .thenReturn(Flux.error(new TimeoutException()))
                .thenReturn(Flux.just("{\"content\":\"未完成\"}"));
        assertEquals("", advice.suggest("暂缺终态投递证据", List.of()));
        assertEquals("", advice.suggest("暂缺终态投递证据", List.of()));
    }

    @Test
    void needsNoModelForFallback() {
        assertEquals("", advice.suggest("暂缺终态投递证据", List.of()));
        verifyNoInteractions(client);
    }
}
