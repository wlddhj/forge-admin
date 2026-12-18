package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

/** 外部结果一律作为不可信数据。只接受结构化数据或文本，忽略链接资源、图片、注解和服务端提示。 */
final class McpResult {
    private static final Pattern SECRET_KEY = Pattern.compile("(?i).*(?:password|secret|token|credential|api[_-]?key|cookie|authorization|private[_-]?key).*");
    private static final Pattern SECRET_TEXT = Pattern.compile(
            "(?i)(?:bearer\\s+|(?:password|secret|token|api[_-]?key)\\s*[:=]\\s*)[\\w.+/=-]+");
    private McpResult() {}

    /** 优先使用 structuredContent，兼容仅在文本块内返回 JSON 的响应。 */
    static String render(JsonNode result, McpAdapter adapter, String token) {
        var data = result.path("structuredContent");
        String text;
        if (data.isObject() || data.isArray()) {
            text = AgentJson.write(project(data, adapter, token, 0));
        } else {
            var parts = new ArrayList<String>();
            for (var item : result.path("content")) {
                if (!"text".equals(item.path("type").stringValue()) || !item.path("text").isString()) continue;
                var value = item.get("text").stringValue().strip();
                if (value.isEmpty()) continue;
                if (value.startsWith("{") || value.startsWith("[")) {
                    try {
                        var json = AgentJson.readCommand(value, JsonNode.class);
                        value = AgentJson.write(project(json, adapter, token, 0));
                    } catch (JacksonException malformed) {
                        throw new McpFailure(McpFailure.Reason.INVALID);
                    }
                } else value = clean(value, token);
                parts.add(value);
                if (parts.size() >= 10) break;
            }
            text = String.join("\n", parts);
        }
        McpFailure.require(!text.isBlank());
        text = clean(text, token);
        return text.length() > 4000 ? text.substring(0, 4000) + "…（结果已截断，请缩小查询范围）" : text;
    }

    private static Object project(JsonNode data, McpAdapter adapter, String token, int depth) {
        if (depth > 7) return "…";
        if (data.isArray()) {
            var items = new ArrayList<>();
            for (var entry : data) {
                if (items.size() >= 20) { items.add("…"); break; }
                items.add(project(entry, adapter, token, depth + 1));
            }
            return items;
        }
        if (data.isObject()) {
            var result = new LinkedHashMap<String, Object>();
            for (var key : data.propertyNames()) {
                if (key.length() > 80 || SECRET_KEY.matcher(key).matches() || !adapter.includesResultField(key)) continue;
                result.put(clean(key, token), project(data.get(key), adapter, token, depth + 1));
                if (result.size() >= 50) break;
            }
            return result;
        }
        if (!data.isString()) return data;
        String value = clean(data.stringValue(), token);
        return value.length() > 600 ? value.substring(0, 600) + "…" : value;
    }

    private static String clean(String text, String token) {
        String value = SECRET_TEXT.matcher(text.replace(token, "[已隐藏]")).replaceAll("[已隐藏]");
        return McpAdapters.redact(value).replaceAll("[\\p{Cc}&&[^\\n\\t]]|[\\u202A-\\u202E\\u2066-\\u2069]", "");
    }
}
