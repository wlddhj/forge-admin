package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpFailure.Stage;

import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 仅在线登记入口使用。解析结果全部通过后直接交给本次 TLS 连接，域名仍用于证书校验。 */
final class McpEndpoint implements AutoCloseable {
    private static final int DNS_TIMEOUT_SECONDS = 2;
    // 解析线程只收域名，无登录或租户状态。系统 DNS 不可中断时限制挂起的线程数。
    private final ThreadPoolExecutor resolver = new ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), Thread.ofPlatform().daemon().name("mcp-resolve-", 0).factory());

    /** 仅允许 HTTPS 域名和标准端口。拒绝隐式端口、IP 字面量、用户信息、参数和路径歧义。 */
    static boolean valid(String endpoint) {
        if (endpoint == null || endpoint.length() > 512 || !endpoint.matches("[!-~]+")) return false;
        try {
            var uri = URI.create(endpoint);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || host.length() > 253
                    || !host.matches("(?i)[a-z0-9.-]+\\.[a-z]{2,63}") || host.toLowerCase(Locale.ROOT).endsWith(".localhost")
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || !uri.equals(uri.normalize())) return false;
            String authority = uri.getRawAuthority();
            return (authority.equals(host) || authority.equals(host + ":443"))
                    && !List.of(uri.getRawPath().split("/")).contains("..")
                    && !uri.getRawPath().toLowerCase(Locale.ROOT).matches(".*%(2e|2f|5c|0d|0a).*");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** 固定一次外呼的全部候选地址，拒绝混合内外网记录，超时计入整轮预算。 */
    List<InetAddress> resolve(URI uri, long deadline) {
        if (!valid(uri.toString())) throw new McpFailure(Reason.DENIED);
        try {
            long remaining = Math.max(0L, deadline - System.nanoTime());
            long budget = Math.min(remaining, TimeUnit.SECONDS.toNanos(DNS_TIMEOUT_SECONDS));
            var future = resolver.submit(() -> InetAddress.getAllByName(uri.getHost()));
            try {
                var resolved = List.of(future.get(budget, TimeUnit.NANOSECONDS));
                if (resolved.isEmpty() || !resolved.stream().allMatch(McpEndpoint::isPublic)) {
                    throw new McpFailure(Reason.ADDRESS);
                }
                return resolved;
            } catch (TimeoutException timeout) {
                throw McpFailure.timeout(Stage.DNS, Math.ceilDiv(budget, TimeUnit.SECONDS.toNanos(1)), false);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new McpFailure(Reason.UNAVAILABLE);
            } finally {
                future.cancel(true);
            }
        } catch (ExecutionException | RejectedExecutionException failure) {
            throw new McpFailure(Reason.UNAVAILABLE);
        }
    }

    /** 只允许公网单播，额外排除共享地址、文档/基准网段及 IPv6 过渡机制。 */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isLoopbackAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] bytes = address.getAddress();
        int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
        if (bytes.length == 4) {
            return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                    && !(a == 192 && (b == 0 || b == 88 && c == 99))
                    && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
                    && !(a == 203 && b == 0 && c == 113);
        }
        int d = bytes[3] & 255;
        return (a & 0xe0) == 0x20 && !(a == 32 && (b == 2 || b == 1 && (c < 2 || c == 13 && d == 184)))
                && !(a == 63 && (b & 240) == 240);
    }

    /** 关闭本组件独占的域名解析池。 */
    @Override public void close() { resolver.shutdownNow(); }
}
