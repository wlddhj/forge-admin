package com.forge.modules.ai.enums;

/**
 * AI 模型类型常量：值须与字典 ai_model_type 的 dict_value 保持一致
 */
public final class AiModelTypes {

    /** 文本生成（对话/文档摘要等文本场景使用） */
    public static final String TEXT = "text";

    /** 聊天协议支持的图文理解模型。 */
    public static final String MULTIMODAL = "multimodal";

    /** 当前是否实现了该能力的模型调用。 */
    public static boolean supportsChat(String type) {
        return TEXT.equals(type) || MULTIMODAL.equals(type);
    }

    private AiModelTypes() {
    }
}
