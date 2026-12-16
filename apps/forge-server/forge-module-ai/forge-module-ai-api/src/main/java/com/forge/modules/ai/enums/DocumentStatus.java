package com.forge.modules.ai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 文档管理与 Agent 知识库共用的解析状态。编码与 ai_document.status 及文档接口保持一致。
 */
@Getter
@AllArgsConstructor
public enum DocumentStatus {

    /** 解析尚未完成，不可检索。 */
    PROCESSING(0, "处理中"),
    /** 仅解析成功的文档可供本人绑定和检索。 */
    COMPLETED(1, "已完成"),
    /** 解析失败，即使保留旧正文也不可检索。 */
    FAILED(2, "失败");

    private final Integer code;
    private final String name;
}