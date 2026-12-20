package com.forge.modules.ai.agent.mcp;

import okhttp3.Call;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.Request;
import okhttp3.Response;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 每次仓库核验 GET 独享的网络计时器。DNS 由 McpEndpoint 单独限时。
 * 同步请求只记录本地阶段起点，不保留地址、连接、请求头或响应内容。
 */
final class McpVerificationTiming extends EventListener {
    /** 阶段名称只取本类常量。按到达顺序计时，未收到的回调不补零。 */
    private record Mark(String label, long startNanos) {}
    private final List<Mark> marks = new ArrayList<>(5);

    private void enter(String label) {
        marks.add(new Mark(label, System.nanoTime()));
    }

    @Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) { enter("TCP 连接"); }
    @Override public void secureConnectStart(Call call) { enter("TLS 握手"); }
    @Override public void secureConnectEnd(Call call, Handshake handshake) { enter("发送请求"); }
    @Override public void requestHeadersEnd(Call call, Request request) { enter("等待响应头"); }

    // OkHttp 开始读取响应头时仍可能在等待首字节。收到完整响应头才切换到正文阶段。
    @Override public void responseHeadersEnd(Call call, Response response) { enter("读取响应体"); }

    /** 只展示实际到达的阶段。最后一段计至超时，耗时均为本地观测值。 */
    String detail() {
        long now = System.nanoTime();
        var text = new StringBuilder();
        for (int i = 0; i < marks.size(); i++) {
            var mark = marks.get(i);
            long end = i + 1 < marks.size() ? marks.get(i + 1).startNanos() : now;
            text.append("，").append(mark.label()).append(" ")
                    .append(TimeUnit.NANOSECONDS.toMillis(end - mark.startNanos())).append(" ms");
        }
        return text.toString();
    }
}
