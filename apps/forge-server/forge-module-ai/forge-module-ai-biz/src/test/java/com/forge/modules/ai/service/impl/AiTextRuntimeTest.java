package com.forge.modules.ai.service.impl;

import com.forge.modules.ai.api.model.AiTextRequest;
import com.forge.modules.ai.api.model.AiTextResult.Status;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiUsageRecorder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 业务模型接口验证备用授权、总时限、结构化结果与实际模型记账。 */
class AiTextRuntimeTest {

    @Test
    void 使用允许的备用并返回实际模型() {
        var models = mock(AiModelResolver.class);
        var client = mock(LlmClient.class);
        var recorder = mock(AiUsageRecorder.class);
        var runtime = new AiTextRuntimeImpl(new AiModuleConfig(), models, client, recorder, new ObjectMapper());
        var primary = model(1L, "primary");
        var backup = model(2L, "backup");
        when(models.resolve(any())).thenAnswer(invocation -> {
            ChatRequest request = invocation.getArgument(0);
            return switch (request.getModelName()) {
                case "primary" -> primary;
                case "backup" -> backup;
                default -> throw new IllegalArgumentException("不应选择请求之外的模型");
            };
        });
        var invalid = response("纯文本");
        var valid = response("{\"summary\":\"完成\"}");
        when(client.chatForDecision(any(), eq(primary), isNull(), isNull(), any(Duration.class))).thenReturn(invalid);
        when(client.chatForDecision(any(), eq(backup), isNull(), isNull(), any(Duration.class)))
                .thenAnswer(invocation -> {
                    Duration remaining = invocation.getArgument(4);
                    assertTrue(remaining.isPositive() && remaining.compareTo(Duration.ofSeconds(10)) <= 0);
                    return valid;
                });

        var result = runtime.generate(new AiTextRequest("test.summary", "primary", null, "已授权内容",
                null, Duration.ofSeconds(10), true, List.of("backup")));

        assertEquals(Status.SUCCESS, result.status());
        assertEquals(2L, result.modelId());
        assertEquals("backup", result.modelName());
        verify(models, times(2)).resolve(any());
        verify(recorder).record(0L, 1L, true, 3, 4, 0);
        verify(recorder).record(0L, 2L, true, 3, 4, 0);
    }

    private AiModelConfig model(long id, String name) {
        var model = new AiModelConfig();
        model.setId(id);
        model.setModelName(name);
        return model;
    }

    private ChatResponse response(String content) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(content);
        response.setInputTokens(3);
        response.setOutputTokens(4);
        return response;
    }
}
