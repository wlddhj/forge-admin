package com.forge.modules.ai.client;

import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.function.Consumer;

/**
 * LLM 客户端门面：基于 ai_model_config 配置直连上游 OpenAI 兼容端点
 */
public interface LlmClient {

    /**
     * 非流式对话
     */
    ChatResponse chat(ChatRequest request, AiModelConfig modelConfig);

    /**
     * 流式对话：元素为 SSE data 帧 JSON 字符串（{"content":"…"} 正文增量、{"reasoning":"…"} 思考增量、
     * [DONE] 结束、{"error":true,"message":"…"} 异常；非思考模型不产生 reasoning 帧）
     */
    Flux<String> stream(ChatRequest request, AiModelConfig modelConfig);

    /** 返回可持久化的流事件。结束帧携带上游提供的用量，传输失败作为异常终止。 */
    Flux<StreamFrame> streamFrames(ChatRequest request, AiModelConfig modelConfig);

    /** 解析本次调用的输出 token 上限，供会话构建输入预算。 */
    Integer resolveOutputTokens(ChatRequest request, AiModelConfig modelConfig);

    /**
     * 决策类调用：流式聚合为完整响应（独立收紧的 decision-timeout），文本增量经 onDelta 回调
     * （决策节点用于推送 THOUGHT 事件），思考增量经 onReasoning 回调（推送 REASONING 事件，可传 null）；
     * 失败时返回 success=false 的响应（由调用方决定重试/降级）
     */
    ChatResponse chatForDecision(ChatRequest request, AiModelConfig modelConfig, Consumer<String> onDelta,
                                 Consumer<String> onReasoning);

    /** 在业务运行的剩余时间内生成结果。两种增量回调均为空时可一次返回完整正文和用量。 */
    ChatResponse chatForDecision(ChatRequest request, AiModelConfig modelConfig, Consumer<String> onDelta,
                                 Consumer<String> onReasoning, Duration remaining);
}
