package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 单 Agent 与团队共用审批、流式总结和用量统计的行为约束。 */
class GraphSupportTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("describePendingCalls：决策缺失分支（团队图漂移已收敛回单一实现）")
    void describePendingCalls_shouldReportMissingDecision() {
        String detail = GraphSupport.describePendingCalls(new AgentGraphState(Map.of()), objectMapper);
        assertEquals("（决策信息缺失）", detail);
    }

    @Test
    @DisplayName("describePendingCalls：空 calls 分支")
    void describePendingCalls_shouldReportEmptyCalls() {
        String detail = GraphSupport.describePendingCalls(
                new AgentGraphState(Map.of(AgentGraphState.DECISION, Map.of("calls", List.of()))), objectMapper);
        assertEquals("（无调用明细）", detail);
    }

    @Test
    @DisplayName("describePendingCalls：正常输出工具与参数（JSON 序列化）")
    void describePendingCalls_shouldRenderToolAndArgs() {
        Map<String, Object> decision = Map.of("calls", List.of(
                Map.of("tool", "sql_query", "args", Map.of("sql", "SELECT 1"))));
        String detail = GraphSupport.describePendingCalls(
                new AgentGraphState(Map.of(AgentGraphState.DECISION, decision)), objectMapper);
        assertTrue(detail.contains("工具: sql_query"));
        assertTrue(detail.contains("SELECT 1"));
    }

    private final LlmClient client = mock(LlmClient.class);
    private final AiModelConfig model = new AiModelConfig();
    private final AgentGraphContext context = new AgentGraphContext(null, Map.of(), null, event -> {}, new AtomicInteger());

    @Test
    @DisplayName("只推送正文，按最终结束帧记录用量，缺失时不估算")
    void summaryKeepsUsageAndHidesReasoning() {
        when(client.streamFrames(any(), any())).thenReturn(Flux.just(StreamFrame.reasoning("思考"),
                StreamFrame.content("你"), StreamFrame.content("好"), StreamFrame.done(10L, 2L)))
                .thenReturn(Flux.just(StreamFrame.content("继续"), StreamFrame.done(null, null)));
        var deltas = new ArrayList<String>();
        var summary = GraphSupport.summarize(context, client, model, "问题", 1000, deltas::add);
        assertEquals(new GraphSupport.Summary("你好", 10, 2), summary);
        assertEquals(List.of("你", "好"), deltas);
        assertEquals(new GraphSupport.Summary("继续", 0, 0),
                GraphSupport.summarize(context, client, model, "问题", 1000, deltas::add));
        verify(client, never()).chat(any(), any());
    }

    @Test
    @DisplayName("空正文触发回退时重新鉴权、刷新参考资料并合计两次模型用量")
    void summaryAddsFallbackUsage() {
        var checks = new AtomicInteger();
        context.setBeforeModel(checks::incrementAndGet);
        context.setLongTermReferences(() -> "参考" + checks.get());
        when(client.streamFrames(any(), any())).thenReturn(Flux.just(StreamFrame.done(8L, 1L)));
        var answer = new ChatResponse();
        answer.setSuccess(true);
        answer.setContent("回答");
        answer.setInputTokens(9);
        answer.setOutputTokens(3);
        when(client.chat(any(), any())).thenAnswer(invocation -> {
            assertEquals("参考2问题", invocation.<ChatRequest>getArgument(0).getContent());
            return answer;
        });
        var deltas = new ArrayList<String>();
        assertEquals(new GraphSupport.Summary("回答", 17, 4),
                GraphSupport.summarize(context, client, model, "问题", 1000, deltas::add));
        assertEquals(List.of("回答"), deltas);
        assertEquals(2, checks.get());
    }

    @Test
    @DisplayName("总结流为空且交接来源失效时不再发送旧汇报")
    void invalidatedSummaryCannotRetryWithOldReports() {
        when(client.streamFrames(any(), any())).thenReturn(Flux.just(StreamFrame.done(8L, 1L)));
        var denied = assertThrows(BusinessException.class, () ->
                GraphSupport.summarize(context, client, model, "旧汇报", 1000, delta -> {},
                        () -> { throw new BusinessException(403, "已撤销交接"); }));
        assertEquals(403, denied.getCode());
        verify(client, never()).chat(any(), any());
    }

    @Test
    @DisplayName("传输失败不重发，隐藏上游报文并保留超时和权限分类")
    void summaryDoesNotRetryStreamErrors() {
        var denied = new BusinessException(403, "无权调用");
        when(client.streamFrames(any(), any())).thenReturn(Flux.error(new IllegalStateException("内部信息")))
                .thenReturn(Flux.error(new TimeoutException())).thenReturn(Flux.error(denied));
        var failed = assertThrows(BusinessException.class,
                () -> GraphSupport.summarize(context, client, model, "问题", 1000, delta -> {}));
        assertEquals(502, failed.getCode());
        assertEquals("流式总结失败", failed.getMessage());
        assertEquals(504, assertThrows(BusinessException.class,
                () -> GraphSupport.summarize(context, client, model, "问题", 1000, delta -> {})).getCode());
        assertSame(denied, assertThrows(BusinessException.class,
                () -> GraphSupport.summarize(context, client, model, "问题", 1000, delta -> {})));
        verify(client, never()).chat(any(), any());
    }

    @Test
    @DisplayName("summaryTimeoutMs/nullToZero 兜底口径")
    void timeoutsAndNulls() {
        assertEquals(60000L, GraphSupport.summaryTimeoutMs(null));
        assertEquals(60000L, GraphSupport.summaryTimeoutMs(-1));
        assertEquals(30000L, GraphSupport.summaryTimeoutMs(30000));
        assertEquals(0, GraphSupport.nullToZero(null));
        assertEquals(3, GraphSupport.nullToZero(3));
    }
}
