package com.forge.modules.ai.agent.mcp;

/** 失败信息和落库分类只取本地枚举，底层网络异常可能包含 URL 或报文，不向调用者透传。 */
final class McpFailure extends RuntimeException {
    enum Reason {
        DISABLED("接入已关闭或服务登记已变更"),
        DENIED("请核对操作权限、工具授权和业务范围"),
        ADDRESS("服务域名解析到非公网地址，已阻止连接。请检查后端 DNS 和代理的 Fake-IP 排除规则，包括域名别名"),
        REMOTE_ERROR("远端工具未完成查询，请核对参数、仓库名称和令牌读取权限"),
        LIMITED("查询过于频繁，请稍后再试"),
        CREDENTIAL("服务凭据缺失、过期或被拒绝，请联系运维人员"),
        TIMEOUT("接收方响应超时"),
        TOO_LARGE("接收方响应超过大小限制"),
        INVALID("服务响应异常或工具声明已变化，请重新测试连接"),
        UNAVAILABLE("服务暂不可用，请检查地址和网络");

        final String message;
        Reason(String message) { this.message = message; }
    }

    /** 仅根据本地协议步骤选择提示，不在审计中拼接远端文本、地址或业务参数。 */
    enum Stage {
        DNS("域名解析"), INIT("初始化"), NOTIFY("初始化通知"), LIST("工具发现"), CALL("工具调用"), HTTP("网络请求");

        final String label;
        Stage(String label) { this.label = label; }

        static Stage of(Object method) {
            return switch (String.valueOf(method)) {
                case "initialize" -> INIT;
                case "notifications/initialized" -> NOTIFY;
                case "tools/list" -> LIST;
                case "tools/call" -> CALL;
                default -> HTTP;
            };
        }
    }

    final Reason reason;
    final String timeoutDetail;

    McpFailure(Reason reason) {
        this(reason, null);
    }

    private McpFailure(Reason reason, String timeoutDetail) {
        super(reason.message);
        this.reason = reason;
        this.timeoutDetail = timeoutDetail;
    }

    /** 区分本地等待超限和远端主动返回的超时，避免将网关超时误判为本地时限不足。 */
    static McpFailure timeout(Stage stage, long seconds, boolean remote) {
        String cause = remote ? "阶段收到远端超时响应" : "阶段超时";
        String limit = stage == Stage.DNS ? "解析上限" : "整轮限时";
        return new McpFailure(Reason.TIMEOUT, stage.label + cause + "（" + limit + " " + seconds + " 秒）");
    }

    static void require(boolean valid) {
        if (!valid) throw new McpFailure(Reason.INVALID);
    }
}
