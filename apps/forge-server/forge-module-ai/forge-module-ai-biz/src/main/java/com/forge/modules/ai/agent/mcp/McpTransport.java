package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 回执服务专用的 Streamable HTTP 通道。无重定向、Cookie、自动发现、跨请求会话缓存或应用层重试。 */
@Component
final class McpTransport implements AutoCloseable {
    static final int MAX_BYTES = 64 * 1024;
    static final int TIMEOUT_SECONDS = 6;
    static final String VERSION = "2025-11-25";
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(2)).build();

    /** 每次人工查询独占会话和累计预算。HTTP 连接池只能复用底层连接。 */
    final class Exchange {
        private final URI endpoint;
        private final String token;
        private final long deadline;
        private String session;
        private int remaining = MAX_BYTES;

        Exchange(URI endpoint, String token, Duration timeout) {
            this.endpoint = endpoint;
            this.token = token;
            this.deadline = System.nanoTime() + timeout.toNanos();
        }

        /** 同一截止时间覆盖建连、握手、分块正文和工具调用。只有初始化响应可分配会话。 */
        String post(Map<String, Object> message) {
            long left = deadline - System.nanoTime();
            if (left <= 0) throw new McpFailure(Reason.TIMEOUT);
            boolean init = "initialize".equals(message.get("method"));
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofNanos(left))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(AgentJson.write(message)));
            if (!init) request.header("MCP-Protocol-Version", VERSION);
            if (session != null) request.header("Mcp-Session-Id", session);

            var pending = http.sendAsync(request.build(), info -> new LimitedBody(remaining));
            HttpResponse<byte[]> response;
            try {
                response = pending.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException timeout) {
                pending.cancel(true);
                throw new McpFailure(Reason.TIMEOUT);
            } catch (InterruptedException interrupted) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new McpFailure(Reason.UNAVAILABLE);
            } catch (ExecutionException failed) {
                for (Throwable cause = failed.getCause(); cause != null; cause = cause.getCause()) {
                    if (cause instanceof McpFailure known) throw known;
                    if (cause instanceof HttpTimeoutException) throw new McpFailure(Reason.TIMEOUT);
                }
                throw new McpFailure(Reason.UNAVAILABLE);
            }
            remaining -= response.body().length;
            int status = response.statusCode();
            if (status == 401 || status == 403) throw new McpFailure(Reason.CREDENTIAL);
            if (status == 429) throw new McpFailure(Reason.LIMITED);
            if (status == 408 || status == 504) throw new McpFailure(Reason.TIMEOUT);
            if (status >= 300) throw new McpFailure(Reason.UNAVAILABLE);
            if (!message.containsKey("id")) {
                McpFailure.require(status == 202 && response.body().length == 0);
                return "";
            }
            McpFailure.require(status == 200);
            if (init) {
                var ids = response.headers().allValues("Mcp-Session-Id");
                McpFailure.require(ids.size() <= 1);
                session = ids.isEmpty() ? null : ids.getFirst();
                McpFailure.require(session == null || session.matches("[!-~]{1,256}"));
            }
            var type = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].trim();
            try {
                String body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response.body())).toString();
                if ("text/event-stream".equalsIgnoreCase(type)) return singleEvent(body);
                McpFailure.require("application/json".equalsIgnoreCase(type));
                return body;
            } catch (CharacterCodingException ex) {
                throw new McpFailure(Reason.INVALID);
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
                McpFailure.require(line.startsWith(":") || line.startsWith("id:") || "event: message".equals(line));
            }
        }
        McpFailure.require(ended);
        return data.toString();
    }

    /** 逐块计数后才交给内存缓冲，分块传输和伪造 Content-Length 也不能绕过上限。 */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int left;

        LimitedBody(int limit) { left = limit; }

        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription upstream) {
            subscription = upstream;
            delegate.onSubscribe(upstream);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer : buffers) {
                if (buffer.remaining() > left) {
                    subscription.cancel();
                    delegate.onError(new McpFailure(Reason.TOO_LARGE));
                    return;
                }
                left -= buffer.remaining();
            }
            delegate.onNext(buffers);
        }
        @Override public void onError(Throwable error) { delegate.onError(error); }
        @Override public void onComplete() { delegate.onComplete(); }
    }

    /** 应用关闭时释放 HTTP 连接。 */
    @Override public void close() { http.close(); }
}
