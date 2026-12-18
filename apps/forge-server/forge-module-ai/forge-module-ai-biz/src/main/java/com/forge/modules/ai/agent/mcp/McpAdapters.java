package com.forge.modules.ai.agent.mcp;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/** 只按已登记服务的 HTTPS 主机精确匹配本地适配器。新增服务在这里显式注册，重复域名会使初始化失败。 */
final class McpAdapters {
    static final McpAdapter GENERIC = new McpAdapter();
    private static final Map<String, McpAdapter> BY_HOST = Map.of(
            GitHubMcpAdapter.HOST, new GitHubMcpAdapter());

    private McpAdapters() {}

    /** 不依据服务编码、工具名、远端声明或请求参数推断身份。未匹配的地址不会获得专用能力。 */
    static McpAdapter resolve(String endpoint) {
        if (!McpEndpoint.valid(endpoint)) return GENERIC;
        return BY_HOST.getOrDefault(URI.create(endpoint).getHost().toLowerCase(Locale.ROOT), GENERIC);
    }

    static boolean reserved(String name) {
        return BY_HOST.values().stream().anyMatch(adapter -> adapter.tools().containsKey(name));
    }

    static String redact(String text) {
        for (var adapter : BY_HOST.values()) text = adapter.redact(text);
        return text;
    }
}
