package com.forge.modules.ai.client;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.system.service.SysConfigService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.content.Media;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * LLM 客户端实现：Spring AI 直连上游 OpenAI 兼容端点。
 * 流式帧契约与原 Python 服务一致：{"content":"…"} 增量 → [DONE]；异常 {"error":true,"message":"…"}
 */
@Slf4j
@Component
public class SpringAiLlmClient implements LlmClient {

    public static final String DONE_FRAME = "[DONE]";

    private static final String FALLBACK_ENABLED_KEY = "ai.model.fallback-enabled";
    private static final int FALLBACK_MAX_CANDIDATES = 3;

    private final OpenAiChatModelFactory modelFactory;
    private final ObjectMapper objectMapper;
    private final AiModelConfigMapper modelConfigMapper;
    private final SysConfigService sysConfigService;
    private final AiModuleConfig aiModuleConfig;
    private final Executor agentExecutor;
    /** 竞速专用池：与图执行隔离（agentExecutor 池内 join 等待竞速任务是历史死锁形态之一） */
    private final Executor toolExecutor;
    private final ModelHealthCache healthCache;
    private final com.forge.modules.ai.config.AiMetrics aiMetrics;
    private final OpenAiCompatStreamClient streamClient;
    private final HttpClient completionHttpClient;
    private final CostMeter meter;

    public SpringAiLlmClient(OpenAiChatModelFactory modelFactory,
                             ObjectMapper objectMapper,
                             AiModelConfigMapper modelConfigMapper,
                             SysConfigService sysConfigService,
                             AiModuleConfig aiModuleConfig,
                             @Qualifier("agentExecutor") Executor agentExecutor,
                             @Qualifier("toolExecutor") Executor toolExecutor,
                             ModelHealthCache healthCache,
                             com.forge.modules.ai.config.AiMetrics aiMetrics,
                             OpenAiCompatStreamClient streamClient,
                             @Qualifier("aiCompletionHttpClient") HttpClient completionHttpClient, CostMeter meter) {
        this.meter = meter;
        this.modelFactory = modelFactory;
        this.objectMapper = objectMapper;
        this.modelConfigMapper = modelConfigMapper;
        this.sysConfigService = sysConfigService;
        this.aiModuleConfig = aiModuleConfig;
        this.agentExecutor = agentExecutor;
        this.toolExecutor = toolExecutor;
        this.healthCache = healthCache;
        this.aiMetrics = aiMetrics;
        this.streamClient = streamClient;
        this.completionHttpClient = completionHttpClient;
    }

    @Override
    public ChatResponse chat(ChatRequest request, AiModelConfig modelConfig) {
        meter.capture(request);
        ChatResponse primary = doChat(request, modelConfig);
        if (Boolean.TRUE.equals(primary.getSuccess())) {
            return primary;
        }
        return failover(request, modelConfig, primary);
    }

    /**
     * 故障转移：主模型失败后按序尝试同类型备用模型（启用状态、排除自身、最多 3 个）。
     * 开关关闭/无备用/全部失败时返回主模型原始失败响应；任何兜底异常不放大故障。
     */
    private ChatResponse failover(ChatRequest request, AiModelConfig primary, ChatResponse primaryResponse) {
        try {
            if (!fallbackEnabled()) {
                return primaryResponse;
            }
            List<AiModelConfig> candidates = fallbackCandidates(primary);
            for (AiModelConfig candidate : candidates) {
                ChatResponse response = doChat(request, candidate);
                if (Boolean.TRUE.equals(response.getSuccess())) {
                    log.warn("LLM 故障转移: 主模型 [{}] 失败({})，切换 [{}] 成功",
                            primary.getModelName(), primaryResponse.getErrorMessage(), candidate.getModelName());
                    return response;
                }
                log.warn("LLM 故障转移: 备用模型 [{}] 失败({})", candidate.getModelName(), response.getErrorMessage());
            }
        } catch (BusinessException denied) {
            throw denied;
        } catch (Exception e) {
            log.warn("LLM 故障转移流程异常，返回主模型原始失败响应", e);
        }
        return primaryResponse;
    }

    /**
     * 开关读取：读取失败视为开启（fail-safe，可用性优先）
     */
    private boolean fallbackEnabled() {
        try {
            String value = sysConfigService.getConfigValueByKey(FALLBACK_ENABLED_KEY);
            return value == null || value.isBlank() || !("0".equals(value.trim()) || "false".equalsIgnoreCase(value.trim()));
        } catch (Exception e) {
            return true;
        }
    }

    private List<AiModelConfig> fallbackCandidates(AiModelConfig primary) {
        List<AiModelConfig> candidates = modelConfigMapper.selectList(new LambdaQueryWrapper<AiModelConfig>()
                .eq(AiModelConfig::getModelType, primary.getModelType())
                .eq(AiModelConfig::getStatus, 1)
                .ne(AiModelConfig::getId, primary.getId())
                // 旧入口的自动转移只使用当前提供商与端点。跨端点备用由业务入口显式授权。
                .eq(primary.getProvider() != null, AiModelConfig::getProvider, primary.getProvider())
                .eq(primary.getApiEndpoint() != null, AiModelConfig::getApiEndpoint, primary.getApiEndpoint())
                .orderByAsc(AiModelConfig::getId)
                .last("LIMIT " + FALLBACK_MAX_CANDIDATES));
        // 健康预筛：近期失败的候选不进入故障转移（零额外探测延迟，失败历史负缓存）
        return candidates.stream()
                .filter(candidate -> !healthCache.recentlyFailed(candidate))
                .toList();
    }

    private ChatResponse doChat(ChatRequest request, AiModelConfig modelConfig) {
        if (request.getAgentDeadlineNanos() != 0L) {
            // 有整轮限时的视觉及总结回退使用可取消的模型通道。
            return doDecisionChat(request, modelConfig, null, null, () -> false, remainingAgentBudget(request));
        }
        ChatResponse response = new ChatResponse();
        response.setModelId(modelConfig.getId());
        response.setProvider(modelConfig.getProvider());
        long start = System.currentTimeMillis();
        CostMeter.Ticket ticket = null;
        try {
            ChatModel chatModel = modelFactory.get(modelConfig);
            Prompt prompt = buildPrompt(request, modelConfig);
            ticket = meter.start(request, modelConfig, resolveOutputTokens(request, modelConfig), () -> false);
            // 全限定名：与本项目 DTO ChatResponse 同名，import 冲突（规范允许的例外）
            org.springframework.ai.chat.model.ChatResponse aiResponse = chatModel.call(prompt);

            response.setSuccess(true);
            response.setModelName(modelConfig.getModelName());
            response.setResponseTime(System.currentTimeMillis() - start);
            if (aiResponse != null) {
                if (aiResponse.getResult() != null && aiResponse.getResult().getOutput() != null) {
                    response.setContent(aiResponse.getResult().getOutput().getText());
                }
                Usage usage = aiResponse.getMetadata() != null ? aiResponse.getMetadata().getUsage() : null;
                if (usage != null) {
                    response.setInputTokens(usage.getPromptTokens());
                    response.setOutputTokens(usage.getCompletionTokens());
                }
            }
            // 空 content 且按 max_tokens 截断：思考类模型（GLM-4.x 等）把预算耗在 reasoning 上，
            // content 恒为空，按成功处理会让上层拿到"空内容"谜团，此处显式判失败给出根因
            if ((response.getContent() == null || response.getContent().isBlank())
                    && aiResponse != null && aiResponse.getResult() != null
                    && aiResponse.getResult().getMetadata() != null
                    && "LENGTH".equalsIgnoreCase(String.valueOf(aiResponse.getResult().getMetadata().getFinishReason()))) {
                response.setSuccess(false);
                response.setErrorMessage("输出被 max_tokens=" + modelConfig.getMaxTokens()
                        + " 截断（思考类模型推理耗尽预算），请调大 max_tokens 或换用非思考模型");
            }
        } catch (BusinessException denied) {
            // 预算拒绝不污染健康状态，也不触发备用模型。
            throw denied;
        } catch (Exception e) {
            String friendly = friendlyError(e);
            log.error("LLM 非流式调用失败 [{}]: {}", modelConfig.getModelName(), friendly, e);
            response.setSuccess(false);
            response.setModelName(modelConfig.getModelName());
            response.setErrorMessage(friendly);
            response.setResponseTime(System.currentTimeMillis() - start);
        } finally {
            if (ticket != null) meter.finish(ticket, response);
        }
        recordHealth(modelConfig, response);
        aiMetrics.llmCall("chat", modelConfig.getModelName(),
                Boolean.TRUE.equals(response.getSuccess()), response.getResponseTime());
        return response;
    }

    /** 成败挂健康负缓存标记（failover 预筛依据） */
    private void recordHealth(AiModelConfig modelConfig, ChatResponse response) {
        if (Boolean.TRUE.equals(response.getSuccess())) {
            healthCache.markHealthy(modelConfig);
        } else {
            healthCache.markFailed(modelConfig);
        }
    }

    @Override
    public Flux<String> stream(ChatRequest request, AiModelConfig modelConfig) {
        return streamFrames(request, modelConfig)
                .mapNotNull(frame -> switch (frame.type()) {
                    case REASONING -> frame.text() == null || frame.text().isEmpty() ? null : reasoningFrame(frame.text());
                    case CONTENT -> frame.text() == null || frame.text().isEmpty() ? null : contentFrame(frame.text());
                    case DONE -> DONE_FRAME;
                })
                .onErrorResume(e -> {
                    String friendly = friendlyStreamError(e);
                    log.error("LLM 流式调用失败 [{}]: {}", modelConfig.getModelName(), friendly, e);
                    return Flux.just(errorFrame(friendly));
                });
    }

    @Override
    public Flux<StreamFrame> streamFrames(ChatRequest request, AiModelConfig modelConfig) {
        meter.capture(request);
        return Flux.defer(() -> {
            aiModuleConfig.requireEnabled();
            Prompt prompt = buildPrompt(request, modelConfig);
            String body = toOpenAiBody(prompt, modelConfig, true, false);
            // 每次订阅单独预留。下游收到 DONE 后可能立即取消，以已观察到的结束帧为准。
            var ticket = meter.hold(request, modelConfig, resolveOutputTokens(request, modelConfig), () -> false);
            Flux<StreamFrame> upstream = Flux.defer(() -> {
                if (body == null) {
                    var stream = springAiStreamFrames(prompt, modelConfig);
                    meter.dispatch(ticket);
                    return stream;
                }
                return streamClient.stream(new OpenAiCompatStreamClient.StreamRequest(
                        chatCompletionsUrl(modelConfig.getApiEndpoint()), modelConfig.getApiKey(), body,
                        streamHeadersTimeout(), () -> meter.dispatch(ticket)));
            });
            var done = new AtomicReference<StreamFrame>();
            var characters = new AtomicInteger();
            return upstream.doOnNext(frame -> {
                if (frame.type() == StreamFrame.Type.DONE) done.set(frame);
                else if (frame.text() != null) characters.addAndGet(frame.text().length());
            }).doFinally(signal -> {
                var last = done.get();
                meter.finish(ticket, last == null ? null : last.promptTokens(),
                        last == null ? null : last.completionTokens(), characters.get(), last != null);
            });
        });
    }

    /** 多模态采用 Spring AI 传输，保留末帧用量和正文事件。 */
    private Flux<StreamFrame> springAiStreamFrames(Prompt prompt, AiModelConfig modelConfig) {
        AtomicReference<Usage> usage = new AtomicReference<>();
        return modelFactory.get(modelConfig).stream(prompt)
                .mapNotNull(response -> {
                    if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
                        usage.set(response.getMetadata().getUsage());
                    }
                    if (response.getResult() == null || response.getResult().getOutput() == null) {
                        return null;
                    }
                    String text = response.getResult().getOutput().getText();
                    return text == null || text.isEmpty() ? null : StreamFrame.content(text);
                })
                .concatWith(Mono.fromSupplier(() -> {
                    Usage total = usage.get();
                    return total == null ? StreamFrame.done(null, null)
                            : StreamFrame.done(asLong(total.getPromptTokens()), asLong(total.getCompletionTokens()));
                }));
    }

    private Long asLong(Number value) {
        return value == null ? null : value.longValue();
    }

    @Override
    public ChatResponse chatForDecision(ChatRequest request, AiModelConfig modelConfig, Consumer<String> onDelta,
                                        Consumer<String> onReasoning) {
        meter.capture(request);
        boolean skipPrimary = healthCache.recentlyFailed(modelConfig);
        if (skipPrimary) {
            log.info("主模型 [{}] 近期失败已标记，跳过直接竞速备用模型", modelConfig.getModelName());
        }
        // 竞速门控：首成功（settle）后，仍在跑的输家不再向下游推增量帧（防 SSE 事件时间线交错污染），
        // 其最终失败也不再写健康负缓存（防误伤刚被其他候选验证过的模型）；线程占用以 decision-timeout 为自然上限
        AtomicBoolean settled = new AtomicBoolean();
        Consumer<String> gatedDelta = onDelta == null ? null
                : delta -> { if (!settled.get()) { onDelta.accept(delta); } };
        Consumer<String> gatedReasoning = onReasoning == null ? null
                : delta -> { if (!settled.get()) { onReasoning.accept(delta); } };
        ChatResponse primary = skipPrimary ? null
                : doDecisionChat(request, modelConfig, gatedDelta, gatedReasoning, () -> false, remainingAgentBudget(request));
        if (primary != null && Boolean.TRUE.equals(primary.getSuccess())) {
            settled.set(true);
            return primary;
        }
        return raceFailover(modelConfig, primary,
                candidate -> doDecisionChat(request, candidate, gatedDelta, gatedReasoning, settled::get, remainingAgentBudget(request)),
                settled, request);
    }

    /** 对话与团队仍可故障转移，每次模型尝试只获得同一整轮截止点的剩余时间。 */
    private static Duration remainingAgentBudget(ChatRequest request) {
        if (request.getAgentDeadlineNanos() == 0L) return null;
        long remaining = request.getAgentDeadlineNanos() - System.nanoTime();
        if (remaining <= 0) throw new BusinessException(504, "Agent 运行超时");
        return Duration.ofNanos(remaining);
    }

    @Override
    public ChatResponse chatForDecision(ChatRequest request, AiModelConfig modelConfig, Consumer<String> onDelta,
                                        Consumer<String> onReasoning, Duration remaining) {
        // 同步业务入口共享总时限。单轮在剩余时限内执行，失败交给业务规则回退。
        return doDecisionChat(request, modelConfig, onDelta, onReasoning, () -> false, remaining);
    }

    private ChatResponse doDecisionChat(ChatRequest request, AiModelConfig modelConfig,
                                        Consumer<String> onDelta, Consumer<String> onReasoning,
                                        BooleanSupplier abandoned, Duration remaining) {
        ChatResponse response = new ChatResponse();
        response.setModelId(modelConfig.getId());
        response.setProvider(modelConfig.getProvider());
        long start = System.currentTimeMillis();
        response.setModelName(modelConfig.getModelName());
        long timeout = aiModuleConfig.getClient().getDecisionTimeout() == null
                ? 45000L : aiModuleConfig.getClient().getDecisionTimeout();
        if (remaining != null) {
            timeout = Math.max(1L, Math.min(timeout, remaining.toMillis()));
        }
        CostMeter.Ticket ticket = null;
        try {
            aiModuleConfig.requireEnabled();
            Prompt prompt = buildPrompt(request, modelConfig);

            // 只消费完整结果的快速业务调用使用连接池，一次取回正文和用量。
            boolean wholeResult = remaining != null && onDelta == null && onReasoning == null
                    && (Integer.valueOf(1).equals(modelConfig.getThinkingDisabled()) || modelConfig.getReasoningEffort() != null);
            String body = toOpenAiBody(prompt, modelConfig, !wholeResult, request.isJsonObjectOutput());
            var prepared = body != null && wholeResult ? textRequest(modelConfig, body, Duration.ofMillis(timeout)) : null;
            ticket = meter.hold(request, modelConfig, resolveOutputTokens(request, modelConfig), abandoned);
            if (prepared != null) {
                meter.dispatch(ticket);
                completeText(prepared, Duration.ofMillis(timeout), response);
            } else if (body != null) {
                completeDecisionNative(modelConfig, body, timeout, onDelta, onReasoning, response, ticket);
            } else {
                // 含图片等 media：回退 Spring AI 通路（无 reasoning 回调）
                completeDecisionLegacy(modelConfig, prompt, timeout, onDelta, response, ticket);
            }
            response.setSuccess(true);
            response.setResponseTime(System.currentTimeMillis() - start);
        } catch (BusinessException denied) {
            // 预算拒绝不污染健康状态，也不触发备用模型。
            throw denied;
        } catch (Exception e) {
            String friendly = friendlyError(e instanceof Exception ex ? ex : new RuntimeException(e));
            String message = String.valueOf(e.getMessage()).toLowerCase();
            boolean timedOut = e instanceof TimeoutException
                    || (e.getCause() instanceof TimeoutException)
                    || e instanceof HttpTimeoutException || e.getCause() instanceof HttpTimeoutException
                    || message.contains("timeout");
            log.error("LLM 决策调用失败 [{}] timeout={}: {}", modelConfig.getModelName(), timedOut, friendly);
            response.setSuccess(false);
            if (response.getErrorCode() == null) response.setErrorCode(timedOut ? "TIMEOUT" : "UPSTREAM_FAILURE");
            response.setErrorMessage(timedOut
                    ? "决策模型响应超时（" + timeout + "ms）"
                    : friendly);
            response.setResponseTime(System.currentTimeMillis() - start);
        } finally {
            if (ticket != null) meter.finish(ticket, response);
        }
        // 竞速输家（胜者已定）且本调用失败：跳过健康负缓存——该失败多因放弃/超时，
        // 不代表模型不可用，写入会误伤刚被胜者验证过的候选
        if (abandoned.getAsBoolean() && !Boolean.TRUE.equals(response.getSuccess())) {
            log.info("LLM 决策竞速输家失败不记健康负缓存 [{}]", modelConfig.getModelName());
        } else if (remaining == null || Boolean.TRUE.equals(response.getSuccess())) {
            recordHealth(modelConfig, response);
        }
        aiMetrics.llmCall("decision", modelConfig.getModelName(),
                Boolean.TRUE.equals(response.getSuccess()), response.getResponseTime());
        return response;
    }

    /** 非流式生成只接收完整正文。超时取消底层 HTTP 请求，总预算覆盖读取响应体的时间。 */
    private HttpRequest textRequest(AiModelConfig model, String body, Duration timeout) {
        URI uri = URI.create(chatCompletionsUrl(model.getApiEndpoint()));
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("模型文本生成端点须使用 HTTPS");
        }
        return HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Authorization", "Bearer " + model.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private void completeText(HttpRequest request, Duration timeout, ChatResponse response) {
        var reply = Mono.fromFuture(completionHttpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()))
                .block(timeout);
        if (reply.statusCode() != 200) {
            throw new OpenAiCompatStreamClient.UpstreamStreamException(reply.statusCode(), null);
        }
        var result = objectMapper.readTree(reply.body());
        // 即使正文不完整，已返回的供应商用量仍应据实结算。缺字段不能伪装成零。
        var usage = result.path("usage");
        if (usage.path("prompt_tokens").isIntegralNumber()) response.setInputTokens(usage.path("prompt_tokens").asInt());
        if (usage.path("completion_tokens").isIntegralNumber()) response.setOutputTokens(usage.path("completion_tokens").asInt());
        var choice = result.path("choices").path(0);
        var content = choice.path("message").path("content");
        response.setOutputLimitReached("length".equalsIgnoreCase(choice.path("finish_reason").asString("")));
        boolean empty = !content.isString() || content.stringValue().isBlank();
        if (result.hasNonNull("error") || empty || response.isOutputLimitReached()) {
            // 保留已收到的计数和安全分类，不能把推理文字或不完整的回答当作可用正文。
            if (empty && choice.isObject() && !result.hasNonNull("error")) response.setErrorCode("EMPTY_OUTPUT");
            throw new IllegalStateException("模型未返回完整文本");
        }
        response.setContent(content.stringValue());
    }

    /**
     * 原生通路聚合：reasoning/content 增量分别回调，usage 取自 DONE 帧
     */
    private void completeDecisionNative(AiModelConfig modelConfig, String body, long timeout,
                                        Consumer<String> onDelta, Consumer<String> onReasoning,
                                        ChatResponse response, CostMeter.Ticket ticket) {
        StringBuilder content = new StringBuilder();
        AtomicReference<StreamFrame> doneRef = new AtomicReference<>();
        String url = chatCompletionsUrl(modelConfig.getApiEndpoint());
        streamClient
                .stream(new OpenAiCompatStreamClient.StreamRequest(url, modelConfig.getApiKey(), body,
                        streamHeadersTimeout(), () -> meter.dispatch(ticket)))
                .doOnNext(frame -> {
                    switch (frame.type()) {
                        case REASONING -> {
                            if (onReasoning != null) {
                                onReasoning.accept(frame.text());
                            }
                        }
                        case CONTENT -> {
                            content.append(frame.text());
                            if (onDelta != null) {
                                onDelta.accept(frame.text());
                            }
                        }
                        case DONE -> doneRef.set(frame);
                    }
                })
                .blockLast(Duration.ofMillis(timeout));

        response.setContent(content.toString());
        StreamFrame done = doneRef.get();
        if (done != null) {
            response.setOutputLimitReached(done.outputLimitReached());
            response.setInputTokens(done.promptTokens() == null ? null : done.promptTokens().intValue());
            response.setOutputTokens(done.completionTokens() == null ? null : done.completionTokens().intValue());
        }
    }

    /**
     * Spring AI 通路聚合（media 回退用）：MessageAggregator 聚合流（含末块 usage），doOnNext 透传文本增量
     */
    private void completeDecisionLegacy(AiModelConfig modelConfig, Prompt prompt, long timeout,
                                        Consumer<String> onDelta, ChatResponse response, CostMeter.Ticket ticket) {
        ChatModel chatModel = modelFactory.get(modelConfig);
        StringBuilder content = new StringBuilder();
        AtomicReference<org.springframework.ai.chat.model.ChatResponse> aggregated =
                new AtomicReference<>();
        MessageAggregator aggregator = new MessageAggregator();
        Flux<org.springframework.ai.chat.model.ChatResponse> withDelta =
                chatModel.stream(prompt).doOnNext(chunk -> {
                    String delta = chunk.getResult() == null || chunk.getResult().getOutput() == null
                            ? null : chunk.getResult().getOutput().getText();
                    if (delta != null && !delta.isEmpty()) {
                        content.append(delta);
                        if (onDelta != null) {
                            onDelta.accept(delta);
                        }
                    }
                });
        meter.dispatch(ticket);
        org.springframework.ai.chat.model.ChatResponse aiResponse =
                aggregator.aggregate(withDelta, aggregated::set)
                        .blockLast(Duration.ofMillis(timeout));

        String text = content.length() > 0 ? content.toString()
                : (aiResponse != null && aiResponse.getResult() != null && aiResponse.getResult().getOutput() != null
                        ? aiResponse.getResult().getOutput().getText() : "");
        response.setContent(text == null ? "" : text);
        org.springframework.ai.chat.model.ChatResponse usageSource =
                aggregated.get() != null ? aggregated.get() : aiResponse;
        if (usageSource != null && usageSource.getMetadata() != null
                && usageSource.getMetadata().getUsage() != null) {
            response.setInputTokens(usageSource.getMetadata().getUsage().getPromptTokens());
            response.setOutputTokens(usageSource.getMetadata().getUsage().getCompletionTokens());
        }
    }

    /**
     * 备用模型并行竞速：按 failover-parallelism 分批并发调用，批内总时延 = 最慢者（替代串行求和）；
     * 任一成功即返回，全败进入下一批；开关关闭/无候选/全败返回主模型原始失败。
     */
    private ChatResponse raceFailover(AiModelConfig primary, ChatResponse primaryResponse,
                                      Function<AiModelConfig, ChatResponse> attempt, AtomicBoolean settled, ChatRequest request) {
        try {
            if (!fallbackEnabled()) {
                return finalResponse(primary, primaryResponse);
            }
            // fail-open：主模型被跳过且候选全部被健康预筛过滤时，仍直接尝试主模型一次（可用性优先）
            List<AiModelConfig> candidates = fallbackCandidates(primary);
            if (candidates.isEmpty() && primaryResponse == null) {
                log.info("决策故障转移: 无可用备用候选（健康预筛后为空），fail-open 重试主模型 [{}]", primary.getModelName());
                return attempt.apply(primary);
            }
            int parallelism = Math.max(1, aiModuleConfig.getClient().getFailoverParallelism() == null
                    ? 1 : aiModuleConfig.getClient().getFailoverParallelism());
            for (int start = 0; start < candidates.size(); start += parallelism) {
                List<AiModelConfig> batch = candidates.subList(start,
                        Math.min(candidates.size(), start + parallelism));
                ChatResponse outcome = raceBatch(primary, batch, attempt, settled, remainingAgentBudget(request));
                if (outcome != null) {
                    return outcome;
                }
            }
        } catch (BusinessException denied) {
            throw denied;
        } catch (Exception e) {
            log.warn("LLM 决策故障转移流程异常，返回主模型原始失败响应", e);
        }
        aiMetrics.failover("exhausted");
        return finalResponse(primary, primaryResponse);
    }

    /**
     * 批内真·首成功竞速：任一候选成功即刻完成（不再按提交顺序 join，慢速候选不拖快成功）；
     * 全部失败返回 null（进入下一批）。其余未完成 future 不再等待（结果丢弃，竞速成本已接受）。
     */
    private ChatResponse raceBatch(AiModelConfig primary, List<AiModelConfig> batch,
                                   Function<AiModelConfig, ChatResponse> attempt, AtomicBoolean settled, Duration budget) {
        CompletableFuture<ChatResponse> firstSuccess = new CompletableFuture<>();
        AtomicInteger remaining =
                new AtomicInteger(batch.size());
        for (AiModelConfig candidate : batch) {
            CompletableFuture.supplyAsync(() -> attempt.apply(candidate), toolExecutor)
                    .whenComplete((response, error) -> {
                        if (error == null && response != null && Boolean.TRUE.equals(response.getSuccess())) {
                            // 首成功即刻 settle：门控后续输家的帧回调与健康负缓存写入
                            settled.compareAndSet(false, true);
                            firstSuccess.complete(response);
                        } else if (remaining.decrementAndGet() == 0 && !firstSuccess.isDone()) {
                            firstSuccess.complete(null);
                        }
                    });
        }
        ChatResponse outcome = (budget == null ? firstSuccess
                : firstSuccess.orTimeout(budget.toNanos(), TimeUnit.NANOSECONDS)).join();
        if (outcome != null) {
            log.warn("LLM 决策故障转移: 主模型 [{}] 失败，竞速切换成功", primary.getModelName());
            aiMetrics.failover("switched");
        } else {
            log.warn("LLM 决策故障转移: 批次全部失败 {}",
                    batch.stream().map(AiModelConfig::getModelName).toList());
        }
        return outcome;
    }

    /** 兜底响应：主模型被跳过（primaryResponse=null）时给出明确的预筛失败文案 */
    private ChatResponse finalResponse(AiModelConfig primary, ChatResponse primaryResponse) {
        if (primaryResponse != null) {
            return primaryResponse;
        }
        ChatResponse response = new ChatResponse();
        response.setSuccess(false);
        response.setModelName(primary.getModelName());
        response.setErrorMessage("主模型近期失败已跳过，且备用模型均不可用（健康预筛过滤或全部失败），请稍后重试");
        return response;
    }

    // ========== Prompt 构建 ==========

    private Prompt buildPrompt(ChatRequest request, AiModelConfig modelConfig) {
        List<Message> messages = new ArrayList<>();
        if (request.getMessages() != null) {
            for (ChatRequest.MessageItem item : request.getMessages()) {
                if (item.getContent() == null || item.getContent().isEmpty()) {
                    continue;
                }
                if ("assistant".equals(item.getRole())) {
                    messages.add(new AssistantMessage(item.getContent()));
                } else if ("system".equals(item.getRole())) {
                    messages.add(new SystemMessage(item.getContent()));
                } else {
                    messages.add(userMessage(item.getContent(), item.getImages()));
                }
            }
        }
        messages.add(userMessage(request.getContent(), request.getImages()));

        OpenAiChatOptions.Builder options = OpenAiChatOptions.builder().model(modelConfig.getModelCode());
        options.temperature(request.getTemperature() == null
                ? modelFactory.resolveTemperature(modelConfig) : request.getTemperature());
        options.maxTokens(resolveOutputTokens(request, modelConfig));
        return new Prompt(messages, options.build());
    }

    @Override
    public Integer resolveOutputTokens(ChatRequest request, AiModelConfig modelConfig) {
        return request.getMaxTokens() == null ? modelFactory.resolveMaxTokens(modelConfig) : request.getMaxTokens();
    }

    private UserMessage userMessage(String text, List<String> images) {
        if (images == null || images.isEmpty()) {
            return new UserMessage(text);
        }
        List<Media> mediaList = new ArrayList<>();
        for (String image : images) {
            if (image == null || image.isBlank()) {
                continue;
            }
            Media.Builder builder = Media.builder()
                    .mimeType(guessMimeType(image));
            if (image.startsWith("http://") || image.startsWith("https://")) {
                try {
                    builder.data(new java.net.URL(image));
                } catch (java.net.MalformedURLException e) {
                    throw new IllegalArgumentException("图片 URL 非法: " + image, e);
                }
            } else {
                builder.data(image);
            }
            mediaList.add(builder.build());
        }
        return UserMessage.builder().text(text).media(mediaList).build();
    }

    private org.springframework.util.MimeType guessMimeType(String image) {
        String lower = image.toLowerCase();
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.contains("/jpg")
                || lower.contains("image/jpeg")) {
            return org.springframework.util.MimeTypeUtils.IMAGE_JPEG;
        }
        if (lower.endsWith(".gif") || lower.contains("image/gif")) {
            return org.springframework.util.MimeTypeUtils.IMAGE_GIF;
        }
        if (lower.endsWith(".webp") || lower.contains("image/webp")) {
            return org.springframework.util.MimeTypeUtils.parseMimeType("image/webp");
        }
        return org.springframework.util.MimeTypeUtils.IMAGE_PNG;
    }

    // ========== SSE 帧（Jackson 序列化保证换行等字符正确转义，等价 Python json.dumps） ==========

    private String contentFrame(String text) {
        return toJson(Map.of("content", text));
    }

    /**
     * 思考增量帧（新增，向后兼容：旧前端 JSON.parse 后无处理逻辑自动忽略）
     */
    private String reasoningFrame(String text) {
        return toJson(Map.of("reasoning", text));
    }

    private String errorFrame(String message) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("error", true);
        frame.put("message", message);
        return toJson(frame);
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException e) {
            return "{\"error\":true,\"message\":\"响应序列化失败\"}";
        }
    }

    // ========== 原生 OpenAI 兼容通路（reasoning 透传） ==========

    /**
     * 将 Prompt 序列化为 chat/completions 请求体；含 media 或未支持消息类型返回 null（调用方回退 Spring AI 通路）。
     * 消息与温度/上限均取自 buildPrompt 产物，保证与旧通路请求语义一致。
     */
    private String toOpenAiBody(Prompt prompt, AiModelConfig modelConfig, boolean stream, boolean jsonObjectOutput) {
        List<Map<String, String>> messages = new ArrayList<>();
        for (Message message : prompt.getInstructions()) {
            if (message instanceof org.springframework.ai.chat.messages.UserMessage userMessage
                    && userMessage.getMedia() != null && !userMessage.getMedia().isEmpty()) {
                return null;
            }
            Map<String, String> item = new LinkedHashMap<>();
            if (message instanceof org.springframework.ai.chat.messages.SystemMessage systemMessage) {
                item.put("role", "system");
                item.put("content", systemMessage.getText());
            } else if (message instanceof AssistantMessage assistantMessage) {
                item.put("role", "assistant");
                item.put("content", assistantMessage.getText());
            } else if (message instanceof org.springframework.ai.chat.messages.UserMessage userMessage) {
                item.put("role", "user");
                item.put("content", userMessage.getText());
            } else {
                return null;
            }
            if (item.get("content") == null) {
                return null;
            }
            messages.add(item);
        }
        if (messages.isEmpty()) {
            return null;
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", modelCodeOf(prompt));
        body.put("messages", messages);
        body.put("stream", stream);
        body.putAll(OpenAiChatModelFactory.reasoningOptions(modelConfig));
        // GLM 文本端点支持 JSON 对象模式。类型和业务校验仍由调用方执行。
        if (jsonObjectOutput && "glm".equalsIgnoreCase(modelConfig.getProvider()) && "text".equalsIgnoreCase(modelConfig.getModelType())) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        if (stream) {
            body.put("stream_options", Map.of("include_usage", true));
        }
        if (prompt.getOptions() instanceof OpenAiChatOptions options) {
            if (options.getTemperature() != null) {
                body.put("temperature", options.getTemperature());
            }
            if (options.getMaxTokens() != null) {
                body.put("max_tokens", options.getMaxTokens());
            }
        }
        return toJson(body);
    }

    private String modelCodeOf(Prompt prompt) {
        if (prompt.getOptions() instanceof OpenAiChatOptions options && options.getModel() != null) {
            return options.getModel();
        }
        throw new IllegalArgumentException("模型编码缺失，无法构造原生流式请求");
    }

    /**
     * apiEndpoint 对齐 Spring AI 约定（baseUrl + /chat/completions）。
     * 与 OpenAiChatModelFactory#normalizeBaseUrl 语义一致：存量数据可能存了完整
     * completions URL，先截去路径后缀再统一拼一次，避免双重后缀 404。
     */
    private String chatCompletionsUrl(String apiEndpoint) {
        String base = apiEndpoint == null ? "" : apiEndpoint.trim();
        String completionsPath = "/chat/completions";
        if (base.endsWith(completionsPath)) {
            base = base.substring(0, base.length() - completionsPath.length());
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + completionsPath;
    }

    /**
     * 原生流式「建连+响应头」超时：默认 120s（上游思考模型按 key 排队时响应头会迟到，
     * 实测 26~60s+ 可放行，60s 会误杀）；决策流另有 decision-timeout 独立收紧不受影响
     */
    private Duration streamHeadersTimeout() {
        Integer timeout = aiModuleConfig.getClient().getStreamHeadersTimeout();
        return Duration.ofMillis(timeout == null || timeout <= 0 ? 120000L : timeout);
    }

    private String friendlyStreamError(Throwable e) {
        if (e instanceof BusinessException denied) return denied.getMessage();
        if (e instanceof OpenAiCompatStreamClient.UpstreamStreamException upstream) {
            // 请求级超时（含上游排队等待）：status=0 且 cause 为 HttpTimeoutException
            Throwable cause = upstream.getCause();
            if (upstream.getStatusCode() == 0 && cause instanceof java.net.http.HttpTimeoutException) {
                return "上游模型排队超时（等待响应头超限），请稍后重试或更换模型";
            }
            return switch (upstream.getStatusCode()) {
                case 401, 403 -> "模型 API 密钥无效或无权限，请检查模型配置";
                case 429 -> "上游模型服务请求过于频繁，请稍后重试";
                case 504 -> "上游模型服务响应超时，请稍后重试";
                case 0 -> "上游模型连接失败: " + e.getMessage();
                default -> "上游模型服务内部错误(" + upstream.getStatusCode() + ")，请稍后重试";
            };
        }
        return friendlyError(e instanceof Exception ex ? ex : new RuntimeException(e));
    }

    // ========== 错误文案（沿用原 PythonServiceErrorHandler 语义） ==========

    private String friendlyError(Exception e) {
        if (e instanceof WebClientResponseException responseException) {
            return switch (responseException.getStatusCode().value()) {
                case 401, 403 -> "模型 API 密钥无效或无权限，请检查模型配置";
                case 429 -> "上游模型服务请求过于频繁，请稍后重试";
                case 504 -> "上游模型服务响应超时，请稍后重试";
                case 500, 502, 503 -> "上游模型服务内部错误，请稍后重试";
                default -> "请求上游模型失败: " + responseException.getStatusCode().value();
            };
        }
        String message = e.getMessage() == null ? "" : e.getMessage();
        if (message.contains("Connection refused") || message.contains("ConnectException")) {
            return "无法连接模型服务端点，请检查模型配置的 API 端点";
        }
        if (message.contains("TimeoutException") || message.contains("timeout")
                || message.contains("ReadTimeout") || message.contains("responseTimeout")) {
            return "模型服务响应超时，请稍后重试";
        }
        return "调用模型服务失败: " + shorten(message);
    }

    private String shorten(String message) {
        return message.length() > 200 ? message.substring(0, 200) + "…" : message;
    }
}
