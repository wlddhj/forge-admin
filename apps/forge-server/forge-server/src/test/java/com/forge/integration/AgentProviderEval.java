package com.forge.integration;

import com.forge.framework.localcache.LocalCaches;
import com.forge.modules.ai.client.ModelHealthCache;
import com.forge.modules.ai.client.OpenAiChatModelFactory;
import com.forge.modules.ai.client.OpenAiCompatStreamClient;
import com.forge.modules.ai.client.SpringAiLlmClient;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.mockito.Mockito.mock;

/** 对真实模型执行隔离的合成样例，只报告时延、结果分类和 token 用量。 */
final class AgentProviderEval {
    private final SpringAiLlmClient live;
    private final AtomicLong tokensIn = new AtomicLong();
    private final AtomicLong tokensOut = new AtomicLong();
    private final AtomicLong usageSamples = new AtomicLong();
    private final String modelCode;
    private final int repeats;

    AgentProviderEval(AiModelConfig model, ObjectMapper json) {
        modelCode = required("FORGE_AGENT_EVAL_MODEL");
        model.setModelCode(modelCode);
        model.setModelName(modelCode);
        model.setApiEndpoint(required("FORGE_AGENT_EVAL_ENDPOINT"));
        model.setApiKey(required("FORGE_AGENT_EVAL_API_KEY"));
        model.setProvider(System.getenv().getOrDefault("FORGE_AGENT_EVAL_PROVIDER", "glm"));
        model.setMaxTokens(4000);
        model.setReasoningEffort(System.getenv().getOrDefault("FORGE_AGENT_EVAL_REASONING_EFFORT", "low"));
        repeats = Integer.parseInt(System.getenv().getOrDefault("FORGE_AGENT_EVAL_REPEATS", "3"));
        if (repeats < 1 || repeats > 20) throw new IllegalArgumentException("FORGE_AGENT_EVAL_REPEATS 必须在 1–20 之间");
        var settings = new AiModuleConfig();
        var caches = new LocalCaches();
        live = new SpringAiLlmClient(new OpenAiChatModelFactory(settings, caches), json, null, null, settings,
                Runnable::run, Runnable::run, new ModelHealthCache(caches, settings), mock(AiMetrics.class),
                new OpenAiCompatStreamClient(json), HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), mock(CostMeter.class));
    }

    /** 真实调用沿用业务的阶段预算，按模型响应收集有返回值的 token 计数。 */
    ChatResponse call(ChatRequest request, AiModelConfig model, Consumer<String> delta, Consumer<String> reasoning,
                      Duration budget) {
        var response = live.chatForDecision(request, model, delta, reasoning, budget);
        if (response.getInputTokens() != null && response.getOutputTokens() != null) {
            usageSamples.incrementAndGet();
            tokensIn.addAndGet(response.getInputTokens());
            tokensOut.addAndGet(response.getOutputTokens());
        }
        return response;
    }

    /** 运行同一场景并打印不含业务正文的汇总，返回未通过业务验收的次数。 */
    long measure(String scenario, Supplier<String> evaluate) {
        long startedIn = tokensIn.get();
        long startedOut = tokensOut.get();
        long startedUsage = usageSamples.get();
        var elapsed = new ArrayList<Long>();
        var outcomes = new ArrayList<String>();
        for (int i = 0; i < repeats; i++) {
            long started = System.nanoTime();
            outcomes.add(evaluate.get());
            elapsed.add(Duration.ofNanos(System.nanoTime() - started).toMillis());
        }
        List<Long> ordered = elapsed.stream().sorted().toList();
        long p95 = ordered.get((int) Math.ceil(ordered.size() * .95) - 1);
        long accepted = outcomes.stream().filter("PASS"::equals).count();
        long invalid = outcomes.stream().filter("INVALID_OUTPUT"::equals).count();
        System.out.printf("AI_EVAL model=%s scenario=%s passed=%d/%d invalid=%d p95Ms=%d inputTokens=%d outputTokens=%d usageSamples=%d outcomes=%s%n",
                modelCode, scenario, accepted, repeats, invalid, p95, tokensIn.get() - startedIn, tokensOut.get() - startedOut,
                usageSamples.get() - startedUsage, outcomes);
        return repeats - accepted;
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少环境变量 " + name);
        return value;
    }
}
