package com.forge.modules.ai.api.agent;

/** 允许进入业务 API 及运行历史的稳定失败分类与安全提示。 */
public enum AgentFailureCode {
    MODEL_TIMEOUT("Agent 运行超时"),
    MODEL_ERROR("模型调用失败，请稍后重试"),
    INVALID_FORMAT("模型输出结构校验失败"),
    BUSINESS_REJECTED("模型结论未满足业务完成条件"),
    EXECUTION_ERROR("业务 Agent 未完成运行");

    private final String message;

    AgentFailureCode(String message) { this.message = message; }

    /** 返回可对外展示的固定提示。更具体的领域拒绝原因由业务 Agent 提供。 */
    public String message() { return message; }
}
