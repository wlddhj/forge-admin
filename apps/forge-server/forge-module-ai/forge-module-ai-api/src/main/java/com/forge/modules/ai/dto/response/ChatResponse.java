package com.forge.modules.ai.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

/**
 * AI对话响应
 */
@Data
public class ChatResponse {
    /**
     * 对话ID
     */
    private Long conversationId;

    /**
     * 消息ID
     */
    private Long messageId;

    /**
     * AI回复内容
     */
    private String content;

    /**
     * 模型名称
     */
    private String modelName;

    /** 实际完成本次响应的模型配置 ID。 */
    private Long modelId;

    /** 实际响应的模型提供商。 */
    private String provider;

    /** 可供调用方区分的错误类型，例如 TIMEOUT 或 UPSTREAM_FAILURE。 */
    private String errorCode;

    /** 仅在上游明确以 length 结束时标记。供试跑识别残缺正文，不根据用量相等推断。 */
    @JsonIgnore
    private transient boolean outputLimitReached;

    /**
     * 输入token数
     */
    private Integer inputTokens;

    /**
     * 输出token数
     */
    private Integer outputTokens;

    /**
     * 响应时间（毫秒）
     */
    private Long responseTime;

    /** 原生流首次返回正文或工具片段的单调时钟位置，仅供同进程的决策节点计时。 */
    @JsonIgnore
    private transient Long firstDeltaNanos;

    /** 同一订阅的流事件顺序抵达，排除空帧和仅含用量的结束帧。 */
    public void markFirstDelta() {
        if (firstDeltaNanos == null) {
            firstDeltaNanos = System.nanoTime();
        }
    }

    /**
     * 是否成功
     */
    private Boolean success;

    /**
     * 错误信息
     */
    private String errorMessage;
}
