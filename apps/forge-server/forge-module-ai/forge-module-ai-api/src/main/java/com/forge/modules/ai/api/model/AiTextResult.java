package com.forge.modules.ai.api.model;

/**
 * 文本生成结果。模型 ID、名称和提供商对应实际执行的最后一次尝试。
 * 模型没有报告用量或请求未发送时，token 字段为空。
 */
public record AiTextResult(Status status, String content, Long modelId, String modelName, String provider,
                           Integer inputTokens, Integer outputTokens, String errorMessage) {

    /** 调用终态，业务方可按错误类型选择自己的降级策略。 */
    public enum Status {
        SUCCESS, NO_MODEL, TIMEOUT, INVALID_OUTPUT, UPSTREAM_FAILURE
    }
}
