package com.forge.modules.ai.service;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Trial;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.TrialRequest;
import com.forge.modules.ai.dto.agent.AgentCreationDtos.TrialFailure;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** 只读样例调用。独立于正式编排、工具执行及业务命令，模型的响应只作为纯文本返回当前请求。 */
@Service
@RequiredArgsConstructor
public class AgentCapabilityTrialService {
    private static final int MAX_SECONDS = 12;
    private static final int MAX_TOKENS = 512;
    private static final int OUTPUT_CHARS = 2400;
    private final AgentCapabilityService capabilities;
    private final AiModelResolver models;
    private final LlmClient llm;

    /** 向导已尝试调用模型但无法签发凭证。这里只传递本次请求的脱敏计数，鉴权和配置错误沿用原异常。 */
    public static final class CreationTrialException extends BusinessException {
        private final TrialFailure failure;

        private CreationTrialException(int code, String message, TrialFailure failure) {
            super(code, message);
            this.failure = failure;
        }

        public TrialFailure failure() {
            return failure;
        }
    }

    /** 挂起调用方事务，仅调用一次决策模型。计入实际模型账单，不创建会话、运行、待办或通知。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Trial run(long id, boolean scheduled, TrialRequest request) {
        return execute(capabilities.resolve(id, request.draft(), scheduled), request);
    }

    /** 能力配置和创建向导共用同一个无工具试跑。只接受当前请求内由服务重新解析的计划。 */
    Trial execute(AgentCapabilityService.Resolved plan, TrialRequest request) {
        var view = plan.view();
        if (!view.fingerprint().equals(request.fingerprint())) {
            throw new BusinessException(409, "生效配置或授权已变化，请刷新预览后再试跑");
        }
        if (!view.issues().isEmpty()) throw new BusinessException(view.issues().getFirst());
        var phases = plan.definition() == null ? List.<AgentDefinition.Phase>of() : plan.definition().phases();
        AgentDefinition.Phase phase = null;
        if (!phases.isEmpty() || request.phase() != null) {
            phase = phases.stream().filter(item -> item.code().equals(request.phase())).findFirst()
                    .orElseThrow(() -> new BusinessException("请选择当前业务定义中的阶段"));
        }
        // 只有无主键的创建向导会生成 trialLimits。普通能力试跑继续使用原有的 12 秒、512 token 限制。
        var limits = view.trialLimits();
        int seconds = limits != null ? limits.timeoutSeconds() : Math.min(MAX_SECONDS, view.budget().timeoutSeconds());
        if (phase != null && phase.timeoutSeconds() != null) seconds = Math.min(seconds, phase.timeoutSeconds());
        int limit = limits != null ? limits.maxTokens() : MAX_TOKENS;
        if (phase != null && phase.maxOutputTokens() != null) limit = Math.min(limit, phase.maxOutputTokens());
        var model = models.withOutputTokenLimit(plan.decision(), limit);
        var message = new ChatRequest.MessageItem();
        message.setRole("system");
        message.setContent(instructions(plan, phase));
        var input = ConversationalAssistantGraph.applyTemplate(plan.config().getUserPromptTemplate(),
                request.input(), view.business());
        if (input.length() + message.getContent().length() > 32000) throw new BusinessException("试跑内容过长，请精简提示词或模板");
        var chat = new ChatRequest();
        chat.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), UserContext.getCurrentUserId(), "TRIAL",
                plan.config().getId(), null, null, null, view.skills().stream().map(skill -> skill.ref()).toList()));
        chat.setContent(input);
        chat.setMessages(List.of(message));
        chat.setMaxTokens(models.outputTokenLimit(model));
        chat.setTemperature(0.0);
        long start = System.nanoTime();
        chat.setAgentDeadlineNanos(start + TimeUnit.SECONDS.toNanos(seconds));
        ChatResponse answer;
        try {
            // 不传工具定义或回调，模型即使生成工具调用文本也不会被解析和执行。
            answer = llm.chatForDecision(chat, model, null, null, Duration.ofSeconds(seconds));
        } catch (BusinessException denied) {
            throw denied;
        } catch (RuntimeException failure) {
            if (limits == null) throw new BusinessException("试跑模型请求失败，请检查模型状态或超时设置");
            // 客户端异常退出也不重发，记录已等待的时间，未知计数保持为空。
            answer = null;
        }
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        if (limits != null) {
            checkCreationAnswer(answer, view.fingerprint(), millis, limit);
        } else if (answer == null || !Boolean.TRUE.equals(answer.getSuccess())
                || answer.getContent() == null || answer.getContent().isBlank()) {
            throw new BusinessException("试跑未获得有效的文本回答");
        }
        String output = answer.getContent();
        return new Trial(view.fingerprint(), output.substring(0, Math.min(output.length(), OUTPUT_CHARS)),
                output.length() > OUTPUT_CHARS, answer.getInputTokens(), answer.getOutputTokens(), millis,
                seconds, models.outputTokenLimit(model));
    }

    /** 供应商可能已经计费。仅明确声明 length 才判定截断，空正文且用满额度时单独提示可能的原因。 */
    private void checkCreationAnswer(ChatResponse answer, String fingerprint, long millis, int limit) {
        Integer input = answer == null ? null : answer.getInputTokens();
        Integer output = answer == null ? null : answer.getOutputTokens();
        int code = 422;
        String reason;
        String message;
        if (answer != null && answer.isOutputLimitReached()) {
            reason = "OUTPUT_LIMIT";
            message = "回答达到输出上限，已被截断。推理也可能占用输出额度，请精简样例或要求模型简短回答。";
        } else if (answer != null && "TIMEOUT".equals(answer.getErrorCode())) {
            code = 504;
            reason = "TIMEOUT";
            message = "模型响应超时。请缩短样例或切换模型后再试。";
        } else if (answer == null || (!Boolean.TRUE.equals(answer.getSuccess()) && !"EMPTY_OUTPUT".equals(answer.getErrorCode()))) {
            code = 502;
            reason = "UPSTREAM_FAILURE";
            message = "模型请求失败，请检查模型服务是否可用。";
        } else if ("EMPTY_OUTPUT".equals(answer.getErrorCode()) || answer.getContent() == null || answer.getContent().isBlank()) {
            reason = "EMPTY_OUTPUT";
            message = output != null && output >= limit
                    ? "已用满输出额度但没有收到正文，推理可能占用了全部额度。请精简样例或切换模型。"
                    : "模型未返回正文。请调整样例或切换模型。";
        } else {
            return;
        }
        throw new CreationTrialException(code, message, new TrialFailure(fingerprint, reason, input, output, millis, limit));
    }

    /** 仅使用静态指导和虚构样例，不调用 prepare、verifyResult 或任何资源加载器。 */
    private String instructions(AgentCapabilityService.Resolved plan, AgentDefinition.Phase phase) {
        var text = new StringBuilder(plan.skillPrompt())
                .append(Objects.toString(plan.config().getSystemPrompt(), "")).append('\n');
        if (plan.definition() != null) {
            text.append("以下业务规则和输出约束优先。\n").append(plan.definition().requiredInstructions()).append('\n');
            if (phase != null) text.append(phase.instructions()).append('\n');
            text.append("结果须符合 JSON Schema。\n").append(AgentJson.resultSchema(plan.definition().resultType())).append('\n');
        }
        return text.append("本次仅作虚构样例的只读试跑，没有任何工具、业务数据或操作权限。"
                + "请只根据样例回答，信息不足时如实说明。禁止声称已查询、修改或通知。").toString();
    }
}
