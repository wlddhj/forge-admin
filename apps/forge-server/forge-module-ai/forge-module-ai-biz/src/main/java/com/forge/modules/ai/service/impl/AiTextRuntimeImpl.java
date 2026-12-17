package com.forge.modules.ai.service.impl;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.model.AiTextRequest;
import com.forge.modules.ai.api.model.AiTextResult;
import com.forge.modules.ai.api.model.AiTextResult.Status;
import com.forge.modules.ai.api.model.AiTextRuntime;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiUsageRecorder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** 解析模型，统一控制业务文本调用的时限、备用范围、输出验证和记账。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiTextRuntimeImpl implements AiTextRuntime {

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(45);
    private static final Duration MAX_TIMEOUT = Duration.ofMinutes(2);

    private final AiModuleConfig config;
    private final AiModelResolver models;
    private final LlmClient client;
    private final AiUsageRecorder usage;
    private final ObjectMapper mapper;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiTextResult generate(AiTextRequest input) {
        if (!Boolean.TRUE.equals(config.getEnabled())) {
            return failure(Status.NO_MODEL, "AI 调用已停用");
        }
        if (input.source() == null || !input.source().matches("[A-Za-z0-9_.-]{1,80}")
                || input.input() == null || input.input().isBlank() || input.fallbackModels().size() > 3
                || input.fallbackModels().stream().anyMatch(String::isBlank)) {
            throw new BusinessException("AI 文本调用参数无效");
        }
        Duration timeout = input.timeout() == null ? DEFAULT_TIMEOUT : input.timeout();
        if (timeout.isNegative() || timeout.isZero()) {
            throw new BusinessException("AI 调用时限须大于零");
        }
        Duration budget = timeout.compareTo(MAX_TIMEOUT) > 0 ? MAX_TIMEOUT : timeout;
        long deadline = System.nanoTime() + budget.toNanos();
        String requestId = UUID.randomUUID().toString();
        ChatRequest request = chatRequest(input);
        List<String> candidates = new ArrayList<>();
        candidates.add(input.modelName());
        candidates.addAll(input.fallbackModels());
        var attempted = new HashSet<Long>();
        AiTextResult result = failure(Status.NO_MODEL, "未找到可用文本模型");
        for (String candidate : candidates) {
            request.setModelName(candidate);
            AiModelConfig model = models.resolve(request);
            if (model == null || !attempted.add(model.getId())) {
                continue;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                return result.modelId() == null ? failure(Status.TIMEOUT, "模型调用超时") : result;
            }
            ChatResponse response = client.chatForDecision(request, model, null, null, Duration.ofNanos(remaining));
            Long userId = UserContext.getCurrentUserId();
            usage.record(userId == null ? 0L : userId, model.getId(),
                    Boolean.TRUE.equals(response.getSuccess()), tokens(response.getInputTokens()),
                    tokens(response.getOutputTokens()), response.getResponseTime() == null ? 0
                            : response.getResponseTime().intValue());
            result = toResult(input, model, response);
            log.info("AI 文本调用 requestId={} tenantId={} source={} modelId={} status={}",
                    requestId, TenantContextHolder.getTenantId(), input.source(), model.getId(), result.status());
            if (result.status() == Status.SUCCESS) {
                return result;
            }
        }
        return result;
    }

    private ChatRequest chatRequest(AiTextRequest input) {
        var request = new ChatRequest();
        request.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), UserContext.getCurrentUserId(),
                "TEXT", null, null, null, null, List.of()));
        request.setContent(input.input());
        request.setTemperature(input.temperature());
        if (input.systemPrompt() != null && !input.systemPrompt().isBlank()) {
            var system = new ChatRequest.MessageItem();
            system.setRole("system");
            system.setContent(input.systemPrompt());
            request.setMessages(List.of(system));
        }
        return request;
    }

    private AiTextResult toResult(AiTextRequest input, AiModelConfig model, ChatResponse response) {
        String content = response.getContent();
        Status status;
        String error = response.getErrorMessage();
        if (!Boolean.TRUE.equals(response.getSuccess())) {
            status = "TIMEOUT".equals(response.getErrorCode()) ? Status.TIMEOUT : Status.UPSTREAM_FAILURE;
        } else if (content == null || content.isBlank() || input.jsonObject() && !containsJsonObject(content)) {
            status = Status.INVALID_OUTPUT;
            error = "模型返回内容不符合预期格式";
        } else {
            status = Status.SUCCESS;
        }
        return new AiTextResult(status, content, model.getId(), model.getModelName(), model.getProvider(),
                response.getInputTokens(), response.getOutputTokens(), error);
    }

    /** 兼容模型在 JSON 前后附加的说明或 Markdown 代码围栏。 */
    private boolean containsJsonObject(String content) {
        int first = content.indexOf('{');
        int last = content.lastIndexOf('}');
        if (first < 0 || last <= first) {
            return false;
        }
        try {
            return mapper.readTree(content.substring(first, last + 1)).isObject();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private int tokens(Integer value) {
        return value == null ? 0 : value;
    }

    private AiTextResult failure(Status status, String message) {
        return new AiTextResult(status, null, null, null, null, null, null, message);
    }
}
