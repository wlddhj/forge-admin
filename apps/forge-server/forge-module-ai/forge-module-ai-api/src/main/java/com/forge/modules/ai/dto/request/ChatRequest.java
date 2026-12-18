package com.forge.modules.ai.dto.request;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.cost.Cost;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * AI对话请求
 */
@Data
public class ChatRequest {
    /** 用户明确选择的本轮个人方法。仅传编号和选择时的重置版本。 */
    @Valid
    private Selection personalMethod;

    /** 仅由执行器设置的计费归属，客户端不能指定租户、执行人或运行编号。 */
    @JsonIgnore
    private Cost.Origin costOrigin;

    /**
     * 对话ID（可选，不传则创建新对话）
     */
    private Long conversationId;

    /**
     * 模型ID
     */
    private Long modelId;

    /**
     * 模型名称
     */
    private String modelName;

    /**
     * 用户消息内容
     */
    @NotBlank(message = "消息内容不能为空")
    private String content;

    /**
     * 是否流式响应
     */
    private Boolean stream = false;

    /**
     * 温度参数（0-2）
     */
    private Double temperature;

    /**
     * 最大输出token数
     */
    private Integer maxTokens;

    /** 服务端类型化调用的原生 JSON 偏好，提供方支持时才生效。 */
    @JsonIgnore
    private boolean jsonObjectOutput;

    /** Agent 在服务端设置的单调时钟截止点，0 表示使用客户端原有时限。 */
    @JsonIgnore
    private long agentDeadlineNanos;

    /**
     * 关联的文档ID列表（可选）
     */
    private List<Long> documentIds;

    /**
     * 消息历史（包含上下文）
     */
    private List<MessageItem> messages;

    /**
     * 本次输入附带图片（URL 或 base64，多模态模型使用）
     */
    private List<String> images;

    @Data
    public static class MessageItem {
        private String role;
        private String content;

        /**
         * 该条消息附带图片（URL 或 base64，多模态模型使用）
         */
        private List<String> images;
    }
}
