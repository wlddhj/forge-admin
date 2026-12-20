package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpFailure.Stage;
import okhttp3.ConnectionPool;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.Proxy;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 只读 Streamable HTTP 通道。禁用重定向、代理、自动重试及压缩。各次查询不共享会话和解析结果。 */
@Component
final class McpTransport implements AutoCloseable {
    static final int MAX_BYTES = 64 * 1024;
    static final String VERSION = "2025-11-25";
    private final McpEndpoint endpoints = new McpEndpoint();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY).protocols(List.of(Protocol.HTTP_1_1))
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            // OkHttp 遇到 503 和 Retry-After: 0 仍可能重新提交 POST。禁止重发认证和业务请求。
            .addNetworkInterceptor(chain -> {
                var response = chain.proceed(chain.request());
                return response.code() == 503 ? response.newBuilder().removeHeader("Retry-After").build() : response;
            })
            .build();

    /** 真实接入和离线演示共用协议解析，演示通道不持有地址或凭据。 */
    interface Channel extends AutoCloseable {
        String post(Map<String, Object> message);

        /** 真实请求在初始化成功后沿用服务端确认的受支持版本。 */
        default void negotiated(String version) {}

        /** 真实通道在整个查询退出时释放连接，离线演示没有网络资源。 */
        @Override default void close() {}
    }

    /** 一个独立通道覆盖本轮握手、发现和至多一次业务调用。 */
    Channel connect(URI endpoint, String token, boolean managed, int timeoutSeconds) {
        return new Exchange(endpoint, token, Duration.ofSeconds(timeoutSeconds), managed);
    }

    /** 独立 GET 不携带 MCP 会话、业务参数或扩展头。只有本地适配器与服务授权都允许时才发送令牌。 */
    static Request verificationRequest(McpAdapter.Verification target, String token) {
        var request = new Request.Builder().url(target.uri().toString())
                .header("Accept", target.accept()).header("Accept-Encoding", "identity")
                .header("User-Agent", "Forge-MCP").header("Cache-Control", "no-cache").get().build();
        if (token == null) return request;
        if (!request.url().host().equals(target.credentialHost())) throw new McpFailure(Reason.DENIED);
        if (!McpProperties.validToken(token)) throw new McpFailure(Reason.CREDENTIAL);
        return request.newBuilder().header("Authorization", "Bearer " + token).build();
    }

    /** 核验仓库公开性，只允许固定域名。在调用前后复核时不能延长原服务的总时限。 */
    String metadata(McpAdapter.Verification target, String token, long deadline) {
        var request = verificationRequest(target, token);
        // 域名解析计入核验时限，独立连接池确保只使用这次校验通过的公网地址。
        var timeout = Duration.ofSeconds(5);
        long start = System.nanoTime();
        long limit = Math.min(deadline, start + timeout.toNanos());
        long budget = limit - start;
        if (budget <= 0) throw McpFailure.verificationTimeout(timeout, budget);
        var timing = new McpVerificationTiming();
        var connection = connectionBuilder(request.url().uri(), true, timeout, limit).eventListener(timing).build();
        try {
            var call = connection.newCall(request);
            long left = limit - System.nanoTime();
            if (left <= 0) throw McpFailure.verificationTimeout(timeout, budget);
            call.timeout().timeout(left, TimeUnit.NANOSECONDS);
            try (var response = call.execute()) {
                return readMetadata(response);
            }
        } catch (CharacterCodingException invalid) {
            throw new McpFailure(Reason.INVALID);
        } catch (InterruptedIOException timeoutError) {
            throw McpFailure.verificationTimeout(timeout, budget, timing);
        } catch (IOException invalid) {
            // 读取响应时到期可能表现为连接被关闭，按本次核验实际采用的截止时间归类。
            if (limit - System.nanoTime() <= 0) throw McpFailure.verificationTimeout(timeout, budget, timing);
            throw new McpFailure(Reason.UNAVAILABLE);
        } finally {
            connection.connectionPool().evictAll();
        }
    }

    /** 只接受完整的 JSON 成功响应。重定向可能指向其他仓库，限流和错误页也不能作为公开证明。 */
    static String readMetadata(Response response) throws IOException {
        if (response.code() == 408 || response.code() == 504) throw McpFailure.verificationGatewayTimeout();
        if (response.code() == 429 || response.code() == 403
                && ("0".equals(response.header("X-RateLimit-Remaining")) || response.header("Retry-After") != null)) {
            throw McpFailure.limited(retryAt(response, Instant.now()));
        }
        // 令牌无效或权限不足时停止，不用匿名请求重试。资源不存在或不可见仍按无法核实处理。
        if ((response.code() == 401 || response.code() == 403) && response.request().header("Authorization") != null) {
            throw new McpFailure(Reason.CREDENTIAL);
        }
        if (response.code() != 200) throw new McpFailure(Reason.DENIED);
        var body = response.body();
        McpFailure.require(body != null && "application/json".equalsIgnoreCase(
                response.header("Content-Type", "").split(";", 2)[0].trim()));
        byte[] bytes = body.byteStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw new McpFailure(Reason.TOO_LARGE);
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    /** 优先使用 Retry-After 的秒数或 HTTP 日期。主限流才采用配额重置时间，忽略过期和异常值。 */
    static Instant retryAt(Response response, Instant now) {
        String retry = response.header("Retry-After");
        if (retry != null) {
            try {
                Instant at = retry.matches("[0-9]{1,10}") ? now.plusSeconds(Long.parseLong(retry))
                        : ZonedDateTime.parse(retry, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                if (at.isAfter(now) && !at.isAfter(now.plus(Duration.ofDays(1)))) return at;
            } catch (DateTimeException ignored) {
                // 不可信响应头仅用于提示，不回显原文，不触发自动重试。
            }
        }
        String reset = response.header("X-RateLimit-Reset");
        if ("0".equals(response.header("X-RateLimit-Remaining")) && reset != null && reset.matches("[0-9]{1,10}")) {
            Instant at = Instant.ofEpochSecond(Long.parseLong(reset));
            if (at.isAfter(now) && !at.isAfter(now.plus(Duration.ofDays(1)))) return at;
        }
        return null;
    }

    /** 各轮复用 HTTP 客户端的安全设置，连接和 DNS 结果只在本轮使用。 */
    private OkHttpClient.Builder connectionBuilder(URI endpoint, boolean managed, Duration timeout, long deadline) {
        var builder = http.newBuilder().connectionPool(new ConnectionPool(1, timeout.toMillis(), TimeUnit.MILLISECONDS))
                .connectTimeout(timeout).readTimeout(timeout).writeTimeout(timeout);
        if (managed) {
            var addresses = endpoints.resolve(endpoint, deadline);
            builder.dns(host -> {
                if (!host.equalsIgnoreCase(endpoint.getHost())) throw new UnknownHostException();
                return addresses;
            });
        }
        return builder;
    }

    /** 在首个请求之前解析一次在线登记的域名。预置地址仅来自受控部署配置。 */
    final class Exchange implements Channel {
        private final URI endpoint;
        private final String token;
        private final long deadline;
        private final Duration timeout;
        private final OkHttpClient connection;
        private String session;
        private String protocol = VERSION;
        private final McpAdapter adapter;
        private int remaining;

        @Override public void negotiated(String version) { protocol = version; }

        Exchange(URI endpoint, String token, Duration timeout) {
            this(endpoint, token, timeout, false);
        }

        Exchange(URI endpoint, String token, Duration timeout, boolean managed) {
            this.endpoint = endpoint;
            this.token = token;
            // 只有在线登记的精确域名可应用专用协议设置，预置回执始终沿用通用限制。
            adapter = managed ? McpAdapters.resolve(endpoint.toString()) : McpAdapters.GENERIC;
            remaining = adapter.maxResponseBytes();
            this.timeout = timeout;
            this.deadline = System.nanoTime() + timeout.toNanos();
            // 初始化、通知、发现和查询在同一轮复用已建立的 TLS 连接，避免重复握手耗尽整轮时限。
            // 每轮独占连接池，严禁跨调用、用户或租户复用连接，断开重连也只能使用本轮核验的地址。
            // 读写和连接不能被 HTTP 客户端的默认时限提前截断，每次 POST 仍只分配整轮剩余时间。
            connection = connectionBuilder(endpoint, managed, timeout, deadline).build();
        }

        /** 正常、超时、撤权、协议失败都立即释放本轮空闲连接。调度线程池仍由组件共享。 */
        @Override
        public void close() {
            connection.connectionPool().evictAll();
        }

        /** 同一截止时间覆盖域名解析、握手、分块正文和业务查询。 */
        @Override
        public String post(Map<String, Object> message) {
            Stage stage = Stage.of(message.get("method"));
            boolean init = stage == Stage.INIT;
            var request = new Request.Builder().url(endpoint.toString())
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json, text/event-stream").header("Accept-Encoding", "identity")
                    .post(RequestBody.create(AgentJson.write(message), MediaType.get("application/json")));
            if (!init) request.header("MCP-Protocol-Version", protocol);
            adapter.requestHeaders().forEach(request::header);
            if (session != null) request.header("Mcp-Session-Id", session);
            var call = connection.newCall(request.build());
            long left = deadline - System.nanoTime();
            if (left <= 0) throw McpFailure.timeout(stage, timeout.toSeconds(), false);
            call.timeout().timeout(left, TimeUnit.NANOSECONDS);
            // HTTP 执行前标记尝试，收到响应头才标记应答。超时或断连不能推断远端是否处理。
            if (stage == Stage.CALL) McpTrace.dispatch(false);
            try (Response response = call.execute()) {
                if (stage == Stage.CALL) McpTrace.dispatch(true);
                int status = response.code();
                if (status == 401 || status == 403) throw new McpFailure(Reason.CREDENTIAL);
                if (status == 429) throw McpFailure.limited(retryAt(response, Instant.now()));
                if (status == 408 || status == 504) throw McpFailure.timeout(stage, timeout.toSeconds(), true);
                if (status >= 300) throw new McpFailure(Reason.UNAVAILABLE);
                var body = response.body();
                McpFailure.require(body != null);
                // 只多读一个字节判断溢出，Content-Length 缺失和分块传输同样受限。
                byte[] bytes = body.byteStream().readNBytes(remaining + 1);
                remaining -= bytes.length;
                if (remaining < 0) throw new McpFailure(Reason.TOO_LARGE);
                if (!message.containsKey("id")) {
                    McpFailure.require(status == 202 && bytes.length == 0);
                    return "";
                }
                McpFailure.require(status == 200);
                if (init) {
                    var ids = response.headers("Mcp-Session-Id");
                    McpFailure.require(ids.size() <= 1);
                    session = ids.isEmpty() ? null : ids.getFirst();
                    McpFailure.require(session == null || session.matches("[!-~]{1,256}"));
                }
                var type = response.header("Content-Type", "").split(";", 2)[0].trim();
                String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if ("text/event-stream".equalsIgnoreCase(type)) return singleEvent(text);
                McpFailure.require("application/json".equalsIgnoreCase(type));
                return text;
            } catch (CharacterCodingException invalid) {
                throw new McpFailure(Reason.INVALID);
            } catch (InterruptedIOException timedOut) {
                throw McpFailure.timeout(stage, timeout.toSeconds(), false);
            } catch (IOException error) {
                // 到期取消有时以连接关闭结束，仍按阻塞的协议步骤归类。
                if (deadline - System.nanoTime() <= 0) throw McpFailure.timeout(stage, timeout.toSeconds(), false);
                throw new McpFailure(Reason.UNAVAILABLE);
            }
        }
    }

    /** 试点只接收以空行结束的单个消息，不处理服务端请求、重连和多事件流。 */
    private static String singleEvent(String body) {
        var data = new StringBuilder();
        boolean ended = false;
        for (String line : body.lines().toList()) {
            if (line.isEmpty()) {
                if (!data.isEmpty()) ended = true;
            } else if (line.startsWith("data:")) {
                McpFailure.require(!ended);
                data.append(line.substring(5)).append('\n');
            } else {
                McpFailure.require(line.startsWith(":") || line.startsWith("id:") || "event: message".equals(line) || "event:message".equals(line));
            }
        }
        McpFailure.require(ended);
        return data.toString();
    }

    /** 应用关闭时释放本组件持有的连接和解析线程。 */
    @Override public void close() {
        endpoints.close();
        http.connectionPool().evictAll();
        http.dispatcher().executorService().shutdown();
    }
}
