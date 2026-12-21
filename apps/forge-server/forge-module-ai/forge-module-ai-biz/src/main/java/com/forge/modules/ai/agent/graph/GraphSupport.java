package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 单 Agent 与团队图共用的审批明细、总结调用与节点参数处理。 */
final class GraphSupport {

    private GraphSupport() {
    }

    /**
     * 待执行高危工具明细（写入审批待办内容展示）：单一实现取单 Agent 版语义
     * （含"决策信息缺失"分支——团队版漂移已合并回此处）
     */
    static String describePendingCalls(AgentGraphState state, ObjectMapper objectMapper) {
        return describePendingCalls(state, objectMapper, null);
    }

    /** MCP 的运行编码包含授权指纹。审批时同时展示本地服务和固定仓库，方便核对参数的实际去向。 */
    static String describePendingCalls(AgentGraphState state, ObjectMapper objectMapper, ToolRegistry registry) {
        Object decisionObj = state.value(AgentGraphState.DECISION).orElse(null);
        if (!(decisionObj instanceof Map<?, ?> decision)) {
            return "（决策信息缺失）";
        }
        Object callsObj = decision.get("calls");
        if (!(callsObj instanceof List<?> calls) || calls.isEmpty()) {
            return "（无调用明细）";
        }
        StringBuilder sb = new StringBuilder();
        for (Object call : calls) {
            if (call instanceof Map<?, ?> c) {
                String name = String.valueOf(c.get("tool"));
                sb.append("工具: ").append(registry == null ? name : registry.approvalLabel(name));
                Object args = c.get("args");
                if (args != null) {
                    try {
                        sb.append("\n参数: ").append(objectMapper.writeValueAsString(args));
                    } catch (Exception ignored) {
                        sb.append("\n参数: ").append(args);
                    }
                }
                sb.append("\n\n");
            }
        }
        return sb.toString().trim();
    }

    /** 总结步骤只记录模型实际返回的 token 数。缺失用量沿用步骤字段的零值，费用由独立账单结算。 */
    record Summary(String answer, int tokensIn, int tokensOut) {}

    /** 使用原生结束帧保留上游用量。只向调用方交付正文增量，知识引用仍由各图核验后统一推送。 */
    static Summary summarize(AgentGraphContext ctx, LlmClient client, AiModelConfig model, String prompt,
                             long timeoutMs, Consumer<String> onContent) {
        return summarize(ctx, client, model, prompt, timeoutMs, onContent, () -> {});
    }

    /** 流式总结没有正文时，允许调用方在重发同一份汇报前复查其来源是否仍可读。 */
    static Summary summarize(AgentGraphContext ctx, LlmClient client, AiModelConfig model, String prompt,
                             long timeoutMs, Consumer<String> onContent, Runnable beforeRetry) {
        ChatRequest request = new ChatRequest();
        request.setTemperature(0.5);
        ctx.checkModelAccess();
        request.setContent(ctx.references() + prompt);
        var text = new StringBuilder();
        // 只取最终用量，避免重复累计流中的统计。传输异常不能当成空回答而再次调用模型。
        var last = client.streamFrames(ctx.budgeted(request), model)
                .onErrorMap(error -> {
                    if (error instanceof BusinessException) return error;
                    return "TIMEOUT".equals(AgentChatIssue.classify(error, false))
                            ? new BusinessException(504, "流式总结超时")
                            : new BusinessException(502, "流式总结失败");
                })
                .doOnNext(frame -> {
                    if (frame.type() == StreamFrame.Type.CONTENT && frame.text() != null && !frame.text().isEmpty()) {
                        text.append(frame.text());
                        onContent.accept(frame.text());
                    }
                })
                .filter(frame -> frame.type() == StreamFrame.Type.DONE)
                .blockLast(ctx.limitWait(Duration.ofMillis(timeoutMs)));
        int input = tokens(last == null ? null : last.promptTokens());
        int output = tokens(last == null ? null : last.completionTokens());
        String answer = text.toString();
        if (!answer.isBlank()) return new Summary(answer, input, output);

        // 空正文回退仍是同一个总结步骤。再次核验权限、重新读取参考资料，并计入两次调用的已知用量。
        ctx.checkModelAccess();
        beforeRetry.run();
        request.setContent(ctx.references() + prompt);
        var response = client.chat(ctx.budgeted(request), model);
        if (!Boolean.TRUE.equals(response.getSuccess())) {
            throw new BusinessException("总结模型调用失败: " + response.getErrorMessage());
        }
        answer = response.getContent() == null ? "" : response.getContent();
        onContent.accept(answer);
        return new Summary(answer, tokens((long) input + tokens(response.getInputTokens())),
                tokens((long) output + tokens(response.getOutputTokens())));
    }

    /** 上游使用长整数，运行步骤使用非负 int，避免异常计数溢出成负数。 */
    private static int tokens(Number value) {
        return value == null ? 0 : (int) Math.clamp(value.longValue(), 0, Integer.MAX_VALUE);
    }

    /**
     * 总结节点超时（配置兜底 60s）
     */
    static long summaryTimeoutMs(Integer summaryTimeout) {
        return summaryTimeout == null || summaryTimeout <= 0 ? 60000L : summaryTimeout;
    }

    /**
     * 决策轮次等 Integer 状态值兜底
     */
    static int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }
}
