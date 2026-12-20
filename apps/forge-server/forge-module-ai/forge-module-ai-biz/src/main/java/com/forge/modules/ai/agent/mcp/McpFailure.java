package com.forge.modules.ai.agent.mcp;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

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

    private static final DateTimeFormatter RETRY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Shanghai"));

    final Reason reason;
    final String timeoutDetail;
    // 核验提示仅使用目标主机名、认证方式和解析后的时间，不保存原始响应、凭据或仓库路径。
    final String verificationHost;
    private final boolean authenticated;
    private final Instant retryAt;

    /** 只持久化已经解析的限流重试秒数，不能记录远端响应头。 */
    Long retryEpochSecond() { return retryAt == null ? null : retryAt.getEpochSecond(); }

    McpFailure(Reason reason) {
        this(reason, null, null, false, null);
    }

    private McpFailure(Reason reason, String timeoutDetail, String verificationHost, boolean authenticated, Instant retryAt) {
        super(reason.message);
        this.reason = reason;
        this.timeoutDetail = timeoutDetail;
        this.verificationHost = verificationHost;
        this.authenticated = authenticated;
        this.retryAt = retryAt;
    }

    /** 没有可信重试时间时仍保留限流分类。 */
    static McpFailure limited(Instant retryAt) {
        return new McpFailure(Reason.LIMITED, null, null, false, retryAt);
    }

    /** 域名直接取自本轮适配器生成的核验地址，不使用 MCP 登记地址或远端错误文本。 */
    McpFailure duringVerification(McpAdapter.Verification target, boolean authenticated) {
        return new McpFailure(reason, timeoutDetail, target.uri().getHost(), authenticated, retryAt);
    }

    /** 授权与执行复核共用本地提示，域名缺失时不推断服务商。 */
    String verificationMessage() {
        if (verificationHost == null) return reason.message;
        return switch (reason) {
            case ADDRESS -> verificationHost + " 解析到了非公网地址，请检查后端 DNS 或将此域名加入代理的 Fake-IP 排除列表";
            case LIMITED -> verificationHost + (authenticated ? " 认证" : " 匿名") + "仓库核验已限流，"
                    + (retryAt == null ? "请稍后重试" : "请于北京时间 " + RETRY_TIME.format(retryAt) + " 后重试");
            case CREDENTIAL -> verificationHost + " 拒绝了认证核验，请检查服务令牌是否有效并允许读取仓库元数据";
            case TIMEOUT -> verificationHost + " " + (timeoutDetail == null ? "仓库核验超时" : timeoutDetail) + "，请稍后重试";
            case UNAVAILABLE -> "无法访问仓库核验服务 " + verificationHost + "，请检查后端网络";
            default -> "无法通过 " + verificationHost + " 确认该仓库公开，请核对仓库名和公开状态";
        };
    }

    /** 核验时限包含 DNS。只用启动时的有效预算生成审计，不能从实际耗时倒推是哪项限制。 */
    static McpFailure verificationTimeout(Duration cap, long budgetNanos) {
        return verificationTimeout(cap, budgetNanos, null);
    }

    /** 未开始网络连接时仅显示时限，防止把预算耗尽误记为已发送请求。 */
    static McpFailure verificationTimeout(Duration cap, long budgetNanos, McpVerificationTiming timing) {
        String limit = budgetNanos >= cap.toNanos() ? "单次核验上限 " + cap.toSeconds() + " 秒"
                : "核验开始时整轮剩余 " + Math.ceilDiv(Math.max(0L, budgetNanos), 1_000_000L) + " 毫秒";
        String steps = timing == null ? "" : timing.detail();
        return new McpFailure(Reason.TIMEOUT, "仓库核验超时（" + limit + steps + "）", null, false, null);
    }

    /** 仓库元数据接口返回超时不代表仓库不可访问或不再公开。 */
    static McpFailure verificationGatewayTimeout() {
        return new McpFailure(Reason.TIMEOUT, "仓库核验服务返回超时响应", null, false, null);
    }

    /** 区分本地等待超限和远端主动返回的超时，避免将网关超时误判为本地时限不足。 */
    static McpFailure timeout(Stage stage, long seconds, boolean remote) {
        String cause = remote ? "阶段收到远端超时响应" : "阶段超时";
        String limit = stage == Stage.DNS ? "解析上限" : "整轮限时";
        return new McpFailure(Reason.TIMEOUT, stage.label + cause + "（" + limit + " " + seconds + " 秒）", null, false, null);
    }

    static void require(boolean valid) {
        if (!valid) throw new McpFailure(Reason.INVALID);
    }
}
