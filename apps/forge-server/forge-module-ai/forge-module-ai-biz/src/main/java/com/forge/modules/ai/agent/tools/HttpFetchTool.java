package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * HTTP 抓取工具：仅允许访问配置白名单域名（SSRF 防护）；白名单含 * 时放行全部域名（仅建议开发环境）
 */
@Component
@RequiredArgsConstructor
public class HttpFetchTool implements AgentTool {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HttpFetchTool.class);

    /** 通配符放行全部域名的告警只打一次，避免逐请求刷日志 */
    private final java.util.concurrent.atomic.AtomicBoolean allowAllWarned = new java.util.concurrent.atomic.AtomicBoolean();

    private final AgentProperties properties;

    private volatile RestClient restClient;

    @Override
    public String name() {
        return "http_fetch";
    }

    @Override
    public String description() {
        return "请求指定 URL 并返回响应文本（仅限白名单域名）";
    }

    @Override
    public String capabilityDescription() { return "读取允许访问的域名下的网页文本"; }

    @Override
    public Effect effect() { return Effect.READ; }

    @Override
    public boolean availableInConversation() {
        return properties.getAllowedHosts() != null && !properties.getAllowedHosts().isEmpty();
    }

    @Override
    public Map<String, Object> inputSchema() {
        return Map.of("type", "object", "required", List.of("url"), "properties", Map.of(
                "url", Map.of("type", "string", "description", parameterSpec().get("url")),
                "method", Map.of("type", "string", "enum", List.of("GET", "HEAD"))));
    }

    @Override
    public Map<String, String> parameterSpec() {
        return Map.of("url", "目标 URL（http/https）", "method", "读取方法 GET 或 HEAD，默认 GET");
    }

    @Override
    public Object execute(Map<String, Object> args) {
        List<String> allowedHosts = properties.getAllowedHosts();
        if (allowedHosts == null || allowedHosts.isEmpty()) {
            throw new BusinessException("HTTP 工具未配置域名白名单，已禁用");
        }
        String url = String.valueOf(args.get("url"));
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception e) {
            throw new BusinessException("URL 非法: " + url);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new BusinessException("仅允许 http/https 协议");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        if (!hostAllowed(host, allowedHosts)) {
            throw new BusinessException("目标域名不在白名单: " + host);
        }

        String method = String.valueOf(args.getOrDefault("method", "GET")).toUpperCase();
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            throw new BusinessException("HTTP 工具仅允许 GET 或 HEAD");
        }
        RestClient client = client();
        int maxBytes = Math.max(1, properties.getHttpMaxResponseBytes());
        CappedRead capped = client.method(HttpMethod.valueOf(method))
                .uri(uri)
                .exchange((request, response) -> {
                    if (!response.getStatusCode().is2xxSuccessful()) {
                        throw new BusinessException("HTTP 请求失败: " + response.getStatusCode());
                    }
                    try (java.io.InputStream body = response.getBody()) {
                        return readCapped(body, maxBytes);
                    }
                });
        // 双层截断:字节层防 OOM(流式读取),字符层防决策上下文膨胀
        String text = capped.body();
        int limit = properties.getToolOutputLimit();
        String result = text.length() > limit ? text.substring(0, limit) + "…(截断)" : text;
        if (capped.truncated()) {
            result += "\n…(响应超过 " + maxBytes + " 字节已截断)";
        }
        return result;
    }

    /** 字节上限读取结果 */
    record CappedRead(String body, boolean truncated) {
    }

    /**
     * 域名白名单判定：精确/后缀匹配（.suffix 或 suffix 均匹配其子域名）；含 * 时放行全部。
     * 通配放行仅建议开发环境，启用时告警一次（SSRF 防护失效）。
     */
    boolean hostAllowed(String host, List<String> allowedHosts) {
        if (allowedHosts.stream().anyMatch("*"::equals)) {
            if (allowAllWarned.compareAndSet(false, true)) {
                log.warn("HTTP 工具白名单配置了通配符 *，已放行全部域名（SSRF 防护失效），仅建议开发环境使用");
            }
            return true;
        }
        return allowedHosts.stream()
                .map(h -> h.toLowerCase().startsWith(".") ? h.toLowerCase() : "." + h.toLowerCase())
                .anyMatch(suffix -> ("." + host).endsWith(suffix));
    }

    /**
     * 流式读取至多 maxBytes 字节(UTF-8),恰好等于上限时探测一个额外字节判断是否真截断
     */
    static CappedRead readCapped(java.io.InputStream in, int maxBytes) throws java.io.IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int total = 0;
        int n;
        while (total < maxBytes && (n = in.read(chunk, 0, Math.min(chunk.length, maxBytes - total))) != -1) {
            buffer.write(chunk, 0, n);
            total += n;
        }
        boolean truncated = total >= maxBytes && in.read() != -1;
        return new CappedRead(buffer.toString(java.nio.charset.StandardCharsets.UTF_8), truncated);
    }

    private RestClient client() {
        if (restClient == null) {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(5_000);
            factory.setReadTimeout(15_000);
            restClient = RestClient.builder().requestFactory(factory).build();
        }
        return restClient;
    }
}
