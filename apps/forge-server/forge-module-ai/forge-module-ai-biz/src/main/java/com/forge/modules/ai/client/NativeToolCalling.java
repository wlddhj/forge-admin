package com.forge.modules.ai.client;

import tools.jackson.databind.ObjectMapper;
import com.forge.framework.localcache.LocalCaches;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.system.service.SysConfigService;
import com.google.common.cache.Cache;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 原生 tool-calling 支持：决策调用优先走 OpenAI tools API（结构化工具选择，无 JSON 协议解析损耗），
 * 文本增量经 onDelta 透传（THOUGHT 事件）；auto 模式下检测到端点不支持 tools 时按模型指纹标记并回退
 * JSON 协议（后续调用直达 json 路径）。模式开关：sys_config ai.agent.tool-calling-mode = auto|native|json。
 */
@Slf4j
@Component
public class NativeToolCalling {

    public static final String MODE_CONFIG_KEY = "ai.agent.tool-calling-mode";

    private final OpenAiChatModelFactory modelFactory;
    private final ObjectMapper objectMapper;
    private final SysConfigService sysConfigService;
    private final AiModuleConfig aiModuleConfig;
    private final CostMeter meter;
    /** 端点不支持 tools 的模型指纹缓存（配置变更指纹变化后自动重新探测） */
    private final Cache<String, Boolean> unsupportedCache;

    public NativeToolCalling(OpenAiChatModelFactory modelFactory,
                             ObjectMapper objectMapper,
                             SysConfigService sysConfigService,
                             AiModuleConfig aiModuleConfig,
                             LocalCaches localCaches, CostMeter meter) {
        this.meter = meter;
        this.modelFactory = modelFactory;
        this.objectMapper = objectMapper;
        this.sysConfigService = sysConfigService;
        this.aiModuleConfig = aiModuleConfig;
        this.unsupportedCache = localCaches.get("ai-native-tools-unsupported",
                b -> b.maximumSize(500));
    }

    /**
     * 当前模型是否走原生 tool-calling（模式开关 + 模型级不支持标记）
     */
    public boolean enabled(AiModelConfig model) {
        String mode = mode();
        if ("json".equals(mode)) {
            return false;
        }
        if (unsupportedCache.getIfPresent(fingerprint(model)) != null) {
            return false;
        }
        return true;
    }

    /**
     * 原生决策调用：tools 注入 + internalToolExecutionEnabled(false)（由图路由接管执行与高危门控），
     * 流式聚合 + decision-timeout；toolCalls 转换为决策 JSON 文本（与 DecisionJsonParser 协议一致），
     * 纯文本回答包装为 final 决策。端点不支持时抛 ToolsUnsupportedException 供调用方回退。
     */
    public ChatResponse call(ChatRequest request, AiModelConfig model,
                             ToolRegistry toolRegistry, Collection<String> allowedTools,
                             Consumer<String> onDelta) {
        return call(request, model, toolRegistry, allowedTools, onDelta, null);
    }

    /** 使用当前运行的有效工具及剩余时限完成一次原生工具决策。 */
    public ChatResponse call(ChatRequest request, AiModelConfig model,
                             ToolRegistry toolRegistry, Collection<String> allowedTools,
                             Consumer<String> onDelta, Duration remaining) {
        long start = System.currentTimeMillis();
        ChatResponse response = new ChatResponse();
        response.setModelName(model.getModelName());
        response.setModelId(model.getId());
        response.setProvider(model.getProvider());
        CostMeter.Ticket ticket = null;
        try {
            ChatModel chatModel = modelFactory.get(model);
            List<ToolCallback> callbacks = new ArrayList<>();
            for (AgentTool tool : toolRegistry.availableTools(allowedTools)) {
                callbacks.add(new AgentToolCallback(tool, objectMapper, toolRegistry.approvalHint(tool)));
            }
            OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                    .model(model.getModelCode())
                    .toolCallbacks(callbacks)
                    // Spring AI 2.0：internalToolExecutionEnabled 已移除，ChatModel 永不内部执行工具，
                    // toolCalls 原样返回由图路由接管执行与高危门控（与旧 internalToolExecutionEnabled(false) 语义一致）
                    .parallelToolCalls(true);
            if (request.getTemperature() != null) {
                optionsBuilder.temperature(request.getTemperature());
            }
            if (model.getMaxTokens() != null) optionsBuilder.maxTokens(model.getMaxTokens());
            List<Message> messages = new ArrayList<>();
            if (request.getMessages() != null) {
                // graph 只为业务运行提供系统消息，保留规则与工具投影的角色边界。
                request.getMessages().stream().filter(message -> "system".equals(message.getRole()))
                        .map(message -> new SystemMessage(message.getContent())).forEach(messages::add);
            }
            messages.add(new UserMessage(request.getContent()));
            Prompt prompt = new Prompt(messages, optionsBuilder.build());

            Duration timeout = Duration.ofMillis(aiModuleConfig.getClient().getDecisionTimeout() == null
                    ? 45000L : aiModuleConfig.getClient().getDecisionTimeout());
            if (remaining != null && remaining.compareTo(timeout) < 0) {
                // 保留剩余预算的纳秒精度，避免在截止点前因毫秒取整误触发 JSON 回退。
                timeout = remaining;
            }
            // 原生决策调用追踪（debug 级：运行时模型配置与工具注入数量）
            log.debug("[native-diag] model={}, thinkingDisabled={}, decisionTimeout={}ms, tools={}",
                    model.getModelName(), model.getThinkingDisabled(), timeout.toMillis(), callbacks.size());
            StringBuilder content = new StringBuilder();
            // FQN-OK 原因：org.springframework.ai.chat.model.ChatResponse 与 com.forge.modules.ai.dto.response.ChatResponse 同名冲突，无法 import 简名
            AtomicReference<org.springframework.ai.chat.model.ChatResponse> aggregated = new AtomicReference<>(); // FQN-OK
            MessageAggregator aggregator = new MessageAggregator();
            ticket = meter.start(request, model, modelFactory.resolveMaxTokens(model), () -> false);
            org.springframework.ai.chat.model.ChatResponse aiResponse = aggregator.aggregate( // FQN-OK
                            chatModel.stream(prompt).doOnNext(chunk -> {
                                var output = chunk.getResult() == null ? null : chunk.getResult().getOutput();
                                String delta = output == null ? null : output.getText();
                                if (output != null && (output.hasToolCalls() || delta != null && !delta.isEmpty())) {
                                    response.markFirstDelta();
                                }
                                if (delta != null && !delta.isEmpty()) {
                                    content.append(delta);
                                    if (onDelta != null) {
                                        onDelta.accept(delta);
                                    }
                                }
                            }), aggregated::set)
                    .blockLast(timeout);

            org.springframework.ai.chat.model.ChatResponse source = // FQN-OK
                    aggregated.get() != null ? aggregated.get() : aiResponse;
            AssistantMessage output = source != null && source.getResult() != null
                    ? source.getResult().getOutput() : null;
            response.setSuccess(true);
            response.setResponseTime(System.currentTimeMillis() - start);
            if (output != null && output.hasToolCalls()) {
                Map<String, Object> decision = new LinkedHashMap<>();
                decision.put("action", "tool");
                List<Map<String, Object>> calls = new ArrayList<>();
                for (AssistantMessage.ToolCall call : output.getToolCalls()) {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("tool", call.name());
                    c.put("args", parseArgs(call.arguments()));
                    calls.add(c);
                }
                decision.put("calls", calls);
                response.setContent(objectMapper.writeValueAsString(decision));
            } else {
                String text = output == null || output.getText() == null ? content.toString() : output.getText();
                Map<String, Object> decision = new LinkedHashMap<>();
                decision.put("action", "final");
                decision.put("answer", text == null ? "" : text);
                response.setContent(objectMapper.writeValueAsString(decision));
            }
            if (source != null && source.getMetadata() != null && source.getMetadata().getUsage() != null) {
                response.setInputTokens(source.getMetadata().getUsage().getPromptTokens());
                response.setOutputTokens(source.getMetadata().getUsage().getCompletionTokens());
            }
        } catch (Exception e) {
            if (isToolsUnsupported(e)) {
                log.warn("模型 [{}] 端点不支持原生 tools，标记并回退 JSON 协议: {}", model.getModelName(), e.getMessage());
                unsupportedCache.put(fingerprint(model), Boolean.TRUE);
                throw new ToolsUnsupportedException("端点不支持原生 tool-calling: " + e.getMessage(), e);
            }
            throw e instanceof RuntimeException runtimeException ? runtimeException : new RuntimeException(e);
        } finally {
            if (ticket != null) meter.finish(ticket, response);
        }
        return response;
    }

    /** 不支持特征：4xx 客户端错误且报文提及 tool/function */
    private boolean isToolsUnsupported(Throwable e) {
        String message = String.valueOf(e.getMessage()).toLowerCase();
        boolean clientError = message.contains("400") || message.contains("404")
                || message.contains("422") || message.contains("bad request")
                || message.contains("invalid_request");
        boolean mentionsTool = message.contains("tool") || message.contains("function");
        return clientError && mentionsTool;
    }

    private String mode() {
        try {
            String value = sysConfigService.getConfigValueByKey(MODE_CONFIG_KEY);
            return value == null || value.isBlank() ? "auto" : value.trim().toLowerCase();
        } catch (Exception e) {
            return "auto";
        }
    }

    private Map<String, Object> parseArgs(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(arguments,
                    objectMapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
        } catch (Exception e) {
            throw new IllegalArgumentException("模型工具参数必须为 JSON 对象", e);
        }
    }

    private String fingerprint(AiModelConfig model) {
        return Objects.toString(model.getId(), "") + "|" + Objects.toString(model.getUpdateTime(), "");
    }

    /** 端点不支持原生 tools：调用方捕获后回退 JSON 协议路径 */
    public static class ToolsUnsupportedException extends RuntimeException {
        public ToolsUnsupportedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
