package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 发现、网页表单、模型参数和真实调用共用一份收窄后的 Schema。不给远端正则、描述或默认值执行机会。 */
final class McpArguments {
    private static final Set<String> ROOT = Set.of("type", "required", "properties", "additionalProperties",
            "$schema", "title", "description", "$defs", "definitions");
    private static final Set<String> FIELD = Set.of("type", "description", "title", "default", "examples",
            "minLength", "maxLength", "minimum", "maximum", "enum", "items", "minItems", "maxItems", "format");
    private static final Set<String> GITHUB_FIELDS = Set.of("owner", "repo", "issue_number", "pullNumber", "method",
            "state", "orderBy", "direction", "labels", "after", "page", "perPage", "sort", "since", "until",
            "sha", "author", "path", "base", "head");
    private static final Set<String> INTEGERS = Set.of("issue_number", "pullNumber", "page", "perPage");
    private static final Pattern SECRET = Pattern.compile("(?i).*(?:password|passwd|secret|credential|token|authorization|api[_-]?key|cookie|private[_-]?key).*");
    private McpArguments() {}

    /** 仅接受常用平面字段。GitHub 的可选高级筛选项不纳入本地能力，必填项不能静默丢弃。 */
    static Map<String, Object> compile(JsonNode input, boolean github) {
        expect("object".equals(input.path("type").stringValue()) && ROOT.containsAll(input.propertyNames()));
        var props = input.path("properties");
        expect((props.isMissingNode() || props.isObject()) && props.size() <= 32);
        var required = new ArrayList<String>();
        var fields = new LinkedHashMap<String, Object>();
        var list = input.path("required");
        expect(list.isMissingNode() || list.isArray());
        for (var item : list) {
            expect(item.isString() && props.has(item.stringValue()) && !required.contains(item.stringValue()));
            required.add(item.stringValue());
        }
        for (var key : props.propertyNames()) {
            if (github && !GITHUB_FIELDS.contains(key) && !required.contains(key)) continue;
            expect(key.matches("[a-zA-Z][a-zA-Z0-9_-]{0,47}") && !SECRET.matcher(key).matches()
                    && !Set.of("constructor", "prototype", "tostring", "valueof").contains(key.toLowerCase(Locale.ROOT)));
            if (github) {
                expect(GITHUB_FIELDS.contains(key));
                if (key.equals("owner") || key.equals("repo")) {
                    expect("string".equals(props.get(key).path("type").stringValue()));
                    required.remove(key);
                    continue;
                }
            }
            fields.put(key, field(props.get(key), github ? key : ""));
        }
        if (github) expect(props.has("owner") && props.has("repo"));
        expect(fields.size() <= 24);
        return Map.of("type", "object", "properties", fields, "required", required, "additionalProperties", false);
    }

    private static Map<String, Object> field(JsonNode node, String githubKey) {
        expect(node.isObject() && FIELD.containsAll(node.propertyNames()));
        String type = node.path("type").stringValue();
        expect(type != null && Set.of("string", "integer", "number", "boolean", "array").contains(type));
        var result = new LinkedHashMap<String, Object>();
        if (INTEGERS.contains(githubKey)) {
            expect("number".equals(type) || "integer".equals(type));
            type = "integer";
        }
        if ("method".equals(githubKey)) expect("string".equals(type));
        result.put("type", type);
        if (type.equals("array")) {
            var items = node.path("items");
            expect("string".equals(items.path("type").stringValue()) && !node.has("enum"));
            result.put("items", field(items, ""));
            bounds(result, node, "minItems", "maxItems", 1, 12);
        } else if (type.equals("string")) {
            bounds(result, node, "minLength", "maxLength", 1, 512);
            if (node.has("enum")) {
                var choices = new ArrayList<String>();
                var options = node.get("enum");
                expect(options.isArray() && options.size() <= 32);
                for (var opt : options) {
                    expect(opt.isString() && opt.stringValue().matches("[a-zA-Z0-9_.:/-]{1,64}"));
                    if (!"method".equals(githubKey) || Set.of("get", "get_comments", "get_labels", "get_reviews", "get_files", "get_commits").contains(opt.stringValue())) {
                        choices.add(opt.stringValue());
                    }
                }
                expect(!choices.isEmpty());
                result.put("enum", choices);
            } else if ("method".equals(githubKey)) result.put("enum", List.of("get"));
        } else {
            expect(!node.has("enum"));
            if (!type.equals("boolean")) {
                bounds(result, node, "minimum", "maximum", INTEGERS.contains(githubKey) ? 1 : -1_000_000_000,
                        "perPage".equals(githubKey) ? 20 : 1_000_000_000);
                if ("perPage".equals(githubKey)) result.put("default", 5);
            }
        }
        return result;
    }

    private static void bounds(Map<String, Object> field, JsonNode node, String min, String max, int low, int high) {
        for (var key : List.of(min, max)) {
            if (!node.has(key)) continue;
            var limit = node.get(key);
            expect(limit.isNumber() && limit.canConvertToInt() && limit.doubleValue() == limit.intValue());
            if (key.equals(min)) low = Math.max(low, limit.intValue());
            else high = Math.min(high, limit.intValue());
        }
        expect(low <= high);
        field.put(min, low);
        field.put(max, high);
    }

    private static void expect(boolean value) {
        if (!value) throw new IllegalArgumentException("暂不支持此工具的参数结构");
    }

    /** 先独立校验，再由后端注入已授权仓库。任何额外字段（含 owner 和 repo）都不得透传。 */
    static Map<String, Object> validate(Tool tool, Map<String, Object> args) {
        if (tool.form() == null || args == null || args.size() > 24) throw invalid();
        var form = tool.form();
        var schema = form.schema();
        var fields = (Map<?, ?>) schema.get("properties");
        if (!fields.keySet().containsAll(args.keySet()) || !args.keySet().containsAll((List<?>) schema.get("required"))) throw invalid();
        var safe = new HashMap<String, Object>();
        for (var entry : args.entrySet()) {
            var rule = (Map<?, ?>) fields.get(entry.getKey());
            Object value = entry.getValue();
            check(rule, value);
            safe.put(entry.getKey(), "integer".equals(rule.get("type")) ? ((Number) value).intValue() : value);
        }
        if (form.github()) {
            String repo = repository(form.repository());
            safe.put("owner", repo.split("/")[0]);
            safe.put("repo", repo.split("/")[1]);
            if (fields.containsKey("perPage") && !safe.containsKey("perPage")) {
                check((Map<?, ?>) fields.get("perPage"), 5);
                safe.put("perPage", 5);
            }
        }
        if (AgentJson.write(safe).length() > 4096) throw invalid();
        return safe;
    }

    static String repository(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9][a-zA-Z0-9-]{0,38}/[a-zA-Z0-9_.-]{1,100}")
                || value.endsWith("/.") || value.endsWith("/..")) {
            throw new BusinessException(400, "请填写授权仓库，格式为 owner/repo");
        }
        return value;
    }

    private static void check(Map<?, ?> field, Object value) {
        switch (String.valueOf(field.get("type"))) {
            case "boolean" -> { if (!(value instanceof Boolean)) throw invalid(); }
            case "integer", "number" -> {
                if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue())
                        || n.doubleValue() < (int) field.get("minimum") || n.doubleValue() > (int) field.get("maximum")
                        || "integer".equals(field.get("type")) && new BigDecimal(n.toString()).stripTrailingZeros().scale() > 0) throw invalid();
            }
            case "string" -> {
                if (!(value instanceof String text) || text.isBlank() || text.chars().anyMatch(Character::isISOControl)
                        || text.length() < (int) field.get("minLength") || text.length() > (int) field.get("maxLength")
                        || field.get("enum") instanceof List<?> allowed && !allowed.contains(text)) throw invalid();
            }
            case "array" -> {
                if (!(value instanceof List<?> items) || items.size() < (int) field.get("minItems")
                        || items.size() > (int) field.get("maxItems")) throw invalid();
                for (var item : items) check((Map<?, ?>) field.get("items"), item);
            }
            default -> throw invalid();
        }
    }

    private static BusinessException invalid() {
        return new BusinessException(400, "请检查工具参数的名称、必填项、类型和取值范围");
    }
}
