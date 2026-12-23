package com.forge.modules.ai.client;

import tools.jackson.databind.ObjectMapper;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.system.service.SysConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 决策类调用单测：流式聚合、增量回调（含 reasoning）、超时失败、备用模型并行竞速首成功即返回（AC2）
 *
 * 分别模拟 SSE 上游和非流式 HTTP 响应，覆盖思考增量与短文本结果。
 */
@ExtendWith(MockitoExtension.class)
class SpringAiLlmClientDecisionTest {

    @Mock
    private HttpClient completionHttpClient;
    @Mock
    private HttpResponse<String> completion;
    @Mock
    private AiModelConfigMapper modelConfigMapper;
    @Mock
    private SysConfigService sysConfigService;
    @Mock
    private OpenAiCompatStreamClient streamClient;

    private AiModuleConfig aiModuleConfig;
    private SpringAiLlmClient client;
    private ExecutorService executor;

    private final AiModelConfig primary = model(1L, "主模型");
    private final AiModelConfig backup = model(2L, "备用模型A");

    @BeforeEach
    void setUp() {
        aiModuleConfig = new AiModuleConfig();
        aiModuleConfig.getClient().setDecisionTimeout(2000);
        executor = Executors.newFixedThreadPool(4);
        client = new SpringAiLlmClient(modelFactory(), new ObjectMapper(), modelConfigMapper,
                sysConfigService, aiModuleConfig, executor, executor,
                new ModelHealthCache(new com.forge.framework.localcache.LocalCaches(), aiModuleConfig),
                com.forge.modules.ai.config.TestAiMetrics.noop(), streamClient, completionHttpClient, mock(CostMeter.class));
        lenient().when(sysConfigService.getConfigValueByKey("ai.model.fallback-enabled")).thenReturn("true");
    }

    private OpenAiChatModelFactory modelFactory() {
        return org.mockito.Mockito.mock(OpenAiChatModelFactory.class);
    }

    private AiModelConfig model(Long id, String name) {
        AiModelConfig config = new AiModelConfig();
        config.setId(id);
        config.setModelName(name);
        config.setModelCode(name);
        config.setModelType("text");
        config.setStatus(1);
        config.setMaxTokens(4096);
        config.setApiEndpoint("https://llm.fake/v4");
        config.setApiKey("sk-test");
        return config;
    }

    private ChatRequest request() {
        ChatRequest request = new ChatRequest();
        request.setContent("决策");
        return request;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void 无增量的快速业务请求一次返回正文和用量(boolean lowEffort) {
        primary.setThinkingDisabled(lowEffort ? 0 : 1);
        primary.setReasoningEffort(lowEffort ? "low" : null);
        when(completion.statusCode()).thenReturn(200);
        when(completion.body()).thenReturn("""
                {"choices":[{"message":{"content":"建议"},"finish_reason":"stop"}],
                 "usage":{"prompt_tokens":18,"completion_tokens":2}}
                """);
        when(completionHttpClient.<String>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.completedFuture(completion));

        var result = client.chatForDecision(request(), primary, null, null, Duration.ofSeconds(1));

        assertThat(result.getContent()).isEqualTo("建议");
        assertThat(result.getInputTokens()).isEqualTo(18);
        assertThat(result.getOutputTokens()).isEqualTo(2);
        verifyNoInteractions(streamClient);
    }

    @Test
    void 低推理请求截断时保留用量和结束原因但不回传残缺正文() {
        primary.setReasoningEffort("low");
        when(completion.statusCode()).thenReturn(200);
        when(completion.body()).thenReturn("""
                {"choices":[{"message":{"content":"部分回答"},"finish_reason":"length"}],
                 "usage":{"prompt_tokens":393,"completion_tokens":1024}}
                """);
        when(completionHttpClient.<String>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.completedFuture(completion));
        var result = client.chatForDecision(request(), primary, null, null, Duration.ofSeconds(1));
        assertThat(result.getSuccess()).isFalse();
        assertThat(result.isOutputLimitReached()).isTrue();
        assertThat(result.getContent()).isNull();
        assertThat(result.getInputTokens()).isEqualTo(393);
        assertThat(result.getOutputTokens()).isEqualTo(1024);
        verifyNoInteractions(streamClient);
    }

    @Test
    void 低推理请求只有推理内容时不当作正文且保留用量() {
        primary.setProvider("glm");
        primary.setReasoningEffort("low");
        when(completion.statusCode()).thenReturn(200);
        when(completion.body()).thenReturn("""
                {"choices":[{"message":{"content":"","reasoning_content":"不可展示的推理"}}],
                 "usage":{"prompt_tokens":393,"completion_tokens":512}}
                """);
        when(completionHttpClient.<String>sendAsync(any(HttpRequest.class), any()))
                .thenReturn(CompletableFuture.completedFuture(completion));
        var result = client.chatForDecision(request(), primary, null, null, Duration.ofSeconds(1));
        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo("EMPTY_OUTPUT");
        assertThat(result.isOutputLimitReached()).isFalse();
        assertThat(result.getContent()).isNull();
        assertThat(result.getInputTokens()).isEqualTo(393);
        assertThat(result.getOutputTokens()).isEqualTo(512);
        verifyNoInteractions(streamClient);
    }

    @Test
    void 快速业务请求超时时取消尚未完成的响应() {
        primary.setThinkingDisabled(1);
        var pending = new CompletableFuture<HttpResponse<String>>();
        when(completionHttpClient.<String>sendAsync(any(HttpRequest.class), any())).thenReturn(pending);

        var result = client.chatForDecision(request(), primary, null, null, Duration.ofMillis(20));

        assertThat(result.getErrorCode()).isEqualTo("TIMEOUT");
        assertThat(pending.isCancelled()).isTrue();
        verifyNoInteractions(streamClient);
    }

    @Test
    void 流式聚合保留截断标记与用量供向导判断() {
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class))).thenReturn(Flux.just(
                StreamFrame.content("部分回答"), new StreamFrame(StreamFrame.Type.DONE, null, 10L, 512L, true)));
        var result = client.chatForDecision(request(), primary, null, null, Duration.ofSeconds(1));
        assertThat(result.isOutputLimitReached()).isTrue();
        assertThat(result.getInputTokens()).isEqualTo(10);
        assertThat(result.getOutputTokens()).isEqualTo(512);
    }

    @Test
    void 流式聚合并回调增量() {
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class))).thenReturn(Flux.just(
                StreamFrame.content("{\"act"), StreamFrame.content("ion\":\"final\"}"),
                StreamFrame.done(10L, 5L)));

        List<String> deltas = new ArrayList<>();
        ChatResponse response = client.chatForDecision(request(), primary, deltas::add, null);

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getContent()).isEqualTo("{\"action\":\"final\"}");
        assertThat(deltas).containsExactly("{\"act", "ion\":\"final\"}");
        assertThat(response.getInputTokens()).isEqualTo(10);
        assertThat(response.getOutputTokens()).isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"glm", "qwen"})
    void 类型化结果仅向支持的文本模型请求原生JSON对象(String provider) {
        primary.setProvider(provider);
        var request = request();
        request.setJsonObjectOutput(true);
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class))).thenReturn(Flux.just(
                StreamFrame.content("{\"answer\":\"正文\"}"), StreamFrame.done(null, null)));

        assertThat(client.chatForDecision(request, primary, null, null).getSuccess()).isTrue();

        var wire = ArgumentCaptor.forClass(OpenAiCompatStreamClient.StreamRequest.class);
        verify(streamClient).stream(wire.capture());
        var body = new ObjectMapper().readTree(wire.getValue().body());
        assertThat(body.path("response_format").path("type").asString("")).isEqualTo("glm".equals(provider) ? "json_object" : "");
    }

    @Test
    void 思考增量经onReasoning回调且不计入正文() {
        primary.setReasoningEffort("low");
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class))).thenReturn(Flux.just(
                StreamFrame.reasoning("先分析"),
                StreamFrame.reasoning("再决策"),
                StreamFrame.content("{\"action\":\"final\"}"),
                StreamFrame.done(null, null)));

        List<String> deltas = new ArrayList<>();
        List<String> reasonings = new ArrayList<>();
        ChatResponse response = client.chatForDecision(request(), primary, deltas::add, reasonings::add);

        assertThat(response.getSuccess()).isTrue();
        assertThat(reasonings).containsExactly("先分析", "再决策");
        assertThat(deltas).containsExactly("{\"action\":\"final\"}");
        assertThat(response.getContent()).isEqualTo("{\"action\":\"final\"}");
        var wire = ArgumentCaptor.forClass(OpenAiCompatStreamClient.StreamRequest.class);
        verify(streamClient).stream(wire.capture());
        var body = new ObjectMapper().readTree(wire.getValue().body());
        assertThat(body.path("thinking").path("type").asString()).isEqualTo("enabled");
        assertThat(body.path("reasoning_effort").asString()).isEqualTo("low");
    }

    @Test
    void 剩余预算短于模型超时时报告实际时限() {
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class))).thenReturn(Flux.never());

        ChatResponse response = client.chatForDecision(request(), primary, null, null, Duration.ofMillis(20));

        assertThat(response.getErrorCode()).isEqualTo("TIMEOUT");
        assertThat(response.getErrorMessage()).contains("20ms");
    }

    @Test
    void 超时返回失败并带超时提示() {
        // 永不发出元素的流触发 decision-timeout（2s）
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class)))
                .thenReturn(Flux.never());
        when(modelConfigMapper.selectList(any())).thenReturn(List.of());

        ChatResponse response = client.chatForDecision(request(), primary, null, null);

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).contains("超时");
    }

    @Test
    void 主失败_备用并行竞速成功() {
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class)))
                .thenReturn(Flux.error(new OpenAiCompatStreamClient.UpstreamStreamException(502, "bad gateway")),
                        Flux.just(StreamFrame.content("{\"action\":\"final\"}"), StreamFrame.done(null, null)));
        when(modelConfigMapper.selectList(any())).thenReturn(List.of(backup));

        ChatResponse response = client.chatForDecision(request(), primary, null, null);

        assertThat(response.getSuccess()).isTrue();
        assertThat(response.getModelName()).isEqualTo("备用模型A");
    }

    @Test
    void 决策流错误信息透传为失败响应() {
        when(streamClient.stream(any(OpenAiCompatStreamClient.StreamRequest.class)))
                .thenReturn(Flux.error(new OpenAiCompatStreamClient.UpstreamStreamException("上游模型连接失败: refused", null)));
        when(modelConfigMapper.selectList(any())).thenReturn(List.of());

        ChatResponse response = client.chatForDecision(request(), primary, null, null);

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getErrorMessage()).isNotBlank();
    }
}
