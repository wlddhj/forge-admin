package com.forge.modules.ai.api.agent;

/** 业务模块在当前身份下核验回执查询范围。跨模块只传递投递指纹，不暴露原始报文。 */
public interface McpReceiptSource {
    String AGENT_CODE = "workflow-callback-diagnosis";
    String SOURCE = "workflow.diagnosis";
    AgentToolDefinition TOOL = AgentToolDefinition.businessLookup("MCP_CALLBACK_RECEIPT", "外部处理回执（MCP）",
            "workflow", "仅管理员在单条流程诊断中手动查询已投递报文的接收方回执");

    /** 对照部署时登记的回调编号，验证实例和最近一次终态投递，返回报文 UTF-8 字节的 SHA-256 小写十六进制。 */
    String authorize(long tenantId, long callbackId, long instanceId, long recordId);
}
