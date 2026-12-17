package com.forge.modules.ai.dto.response;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * 消息响应
 */
@Data
public class MessageResponse {
    private Long id;
    private Long conversationId;
    private String role;  // user/assistant/system
    private String content;
    /**
     * 思考内容（思考模型 reasoning_content，仅 assistant 消息携带）
     */
    private String reasoningContent;
    /** 回复是否完整。0 失败或断流，1 完成。 */
    private Integer status;
    /** 助手回复是否记录了父问题编号。旧回复缺失时不显示从问答提取偏好的入口。 */
    private boolean questionLinked;
    private Integer inputTokens;
    private Integer outputTokens;
    private LocalDateTime createTime;
}
