package com.forge.modules.ai.agent;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.TimeoutException;

/** 对话异常的固定分类。只认本地异常类型、业务码和已存状态，禁止解析错误正文、回答或模型生成的工具参数。 */
public final class AgentChatIssue {
    private static final Set<String> RETRYABLE = Set.of("TIMEOUT", "TOOL_FAILED", "MODEL_ERROR", "RUN_FAILED");

    private AgentChatIssue() {}

    /** 图框架及并行执行器可能包装原始异常。缺少细节时区分整轮失败与单次查询失败。 */
    public static String classify(Throwable failure, boolean tool) {
        for (int depth = 0; failure != null && depth < 16; depth++, failure = failure.getCause()) {
            if (failure instanceof BusinessException business) {
                if (Integer.valueOf(403).equals(business.getCode())) return "ACCESS_DENIED";
                if (Integer.valueOf(504).equals(business.getCode())) return "TIMEOUT";
                if (!tool && Integer.valueOf(502).equals(business.getCode())) return "MODEL_ERROR";
            }
            if (failure instanceof TimeoutException || failure instanceof SocketTimeoutException
                    || failure instanceof HttpTimeoutException) return "TIMEOUT";
        }
        return tool ? "TOOL_FAILED" : "RUN_FAILED";
    }

    /** 审批、运行和工具分别有结论。即使模型返回了回答，也要指出查询未完成。 */
    public static String resolve(AiAgentRun run, Collection<AiAgentRunStep> steps) {
        if ("UNCERTAIN".equals(run.getFailureCode())) return "UNCERTAIN";
        if (run.getChatApproval() != null && "REJECTED".equals(run.getChatApproval().status())) return "REJECTED";
        if (AiAgentRun.STATUS_CANCELLED.equals(run.getStatus())) return "CANCELLED";
        boolean failed = AiAgentRun.STATUS_FAILED.equals(run.getStatus());
        if (!failed && !AiAgentRun.STATUS_SUCCEEDED.equals(run.getStatus())) return null;
        String code = run.getFailureCode();
        if (run.getChatApproval() != null && "PENDING".equals(run.getChatApproval().status())) return "UNCERTAIN";
        if ("ACCESS_DENIED".equals(code)) return code;
        String query = null;
        for (var step : steps) {
            if (!"TOOL".equals(step.getStepType()) || !"FAILED".equals(step.getStatus())) continue;
            if ("ACCESS_DENIED".equals(step.getErrorMsg())) return "ACCESS_DENIED";
            if ("TIMEOUT".equals(step.getErrorMsg())) query = "TIMEOUT";
            else if (query == null) query = "TOOL_FAILED";
        }
        if (failed && ("TIMEOUT".equals(code) || "MODEL_ERROR".equals(code))) return code;
        return query == null && failed ? "RUN_FAILED" : query;
    }

    /** 仅明确结束的失败才允许人工重新发起。无法判定外部执行结果时不能重放。 */
    public static boolean retryable(String issue) {
        return issue != null && RETRYABLE.contains(issue);
    }
}
