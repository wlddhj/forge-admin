package com.forge.modules.ai.api.model;

import java.time.Duration;
import java.util.List;

/**
 * 文本生成请求。模型名为目录中的名称或编码，省略时按默认策略选择。
 *
 * @param source 业务场景编码，用于调用审计
 * @param modelName 首选模型名称或编码
 * @param systemPrompt 系统指令，可为空
 * @param input 业务已授权发送的文本
 * @param temperature 采样温度，空值使用模型配置
 * @param timeout 模型调用总时限，空值由 AI 模块决定
 * @param jsonObject 是否要求响应包含一个可解析的 JSON 对象，业务字段仍由调用方校验
 * @param fallbackModels 调用方明确允许的备用模型名称或编码，按顺序且在剩余时限内尝试
 */
public record AiTextRequest(String source, String modelName, String systemPrompt, String input, Double temperature,
                            Duration timeout, boolean jsonObject, List<String> fallbackModels) {

    public AiTextRequest {
        fallbackModels = fallbackModels == null ? List.of() : List.copyOf(fallbackModels);
    }
}
