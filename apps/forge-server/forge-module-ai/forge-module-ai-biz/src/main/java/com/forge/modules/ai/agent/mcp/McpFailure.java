package com.forge.modules.ai.agent.mcp;

/** 失败信息和落库分类只取本地枚举，底层网络异常可能包含 URL 或报文，不向调用者透传。 */
final class McpFailure extends RuntimeException {
    enum Reason {
        DISABLED("当前租户未启用有效的回执服务"),
        DENIED("请核对流程排查权限、工具授权和回调订阅范围"),
        LIMITED("查询过于频繁，请稍后再试"),
        CREDENTIAL("服务凭据缺失、过期或被拒绝，请联系运维人员"),
        TIMEOUT("接收方响应超时"),
        TOO_LARGE("接收方响应超过大小限制"),
        INVALID("接收方响应不符合回执约定"),
        UNAVAILABLE("回执服务暂不可用");

        final String message;
        Reason(String message) { this.message = message; }
    }

    final Reason reason;

    McpFailure(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    static void require(boolean valid) {
        if (!valid) throw new McpFailure(Reason.INVALID);
    }
}
