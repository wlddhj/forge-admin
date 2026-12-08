package com.forge.modules.ai.api.model;

/** 供业务模块调用文本生成模型的公共入口。业务模块负责授权、输入脱敏和业务结果校验。 */
public interface AiTextRuntime {

    /** 同步调用，返回实际模型、用量和可判断的终态。已获授权的输入会发往请求允许的模型。 */
    AiTextResult generate(AiTextRequest request);
}
