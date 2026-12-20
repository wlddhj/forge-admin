package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** GitHub 各只读工具的本地参数契约。发现时生成表单，执行时对历史授权快照也应用当前限制。 */
final class GitHubMcpInputs {
    private static final Set<String> BOUND = Set.of("owner", "repo");
    private static final Set<String> INTEGERS = Set.of("issue_number", "pullNumber", "page", "perPage");
    private static final Map<String, Set<String>> FIELDS = Map.of(
            "list_issues", Set.of("owner", "repo", "state", "orderBy", "direction", "labels", "after", "since", "page", "perPage"),
            "issue_read", Set.of("owner", "repo", "method", "issue_number", "page", "perPage", "after"),
            "list_pull_requests", Set.of("owner", "repo", "base", "head", "direction", "sort", "state", "page", "perPage"),
            "pull_request_read", Set.of("owner", "repo", "method", "pullNumber", "page", "perPage"),
            "list_commits", Set.of("owner", "repo", "author", "path", "sha", "since", "until", "page", "perPage"));
    private static final Map<String, List<String>> METHODS = Map.of(
            "issue_read", List.of("get", "get_comments", "get_labels"),
            "pull_request_read", List.of("get", "get_files", "get_commits", "get_reviews", "get_comments"));
    private static final Map<String, List<String>> PR_OPTIONS = Map.of(
            "state", List.of("open", "closed", "all"), "direction", List.of("asc", "desc"),
            "sort", List.of("created", "updated", "popularity", "long-running"));
    private static final Map<String, String> NUMBERS = Map.of("issue_read", "issue_number", "pull_request_read", "pullNumber");

    private GitHubMcpInputs() {}

    /** 服务不得省略详情编号或把读取方式改成可选字段。未知可选参数不进入模型或试查表单。 */
    static Map<String, Object> compile(String name, JsonNode schema) {
        var result = McpArguments.compile(schema, FIELDS.get(name), BOUND, (key, field) -> narrow(name, key, field));
        if (NUMBERS.containsKey(name)) {
            McpArguments.expect(((List<?>) result.get("required")).containsAll(List.of("method", NUMBERS.get(name))));
        }
        return result;
    }

    /** 只取远端声明与本地范围的交集。默认页大小也必须满足服务声明的上下限。 */
    private static void narrow(String name, String key, Map<String, Object> field) {
        if (INTEGERS.contains(key)) {
            McpArguments.expect(Set.of("integer", "number").contains(field.get("type")));
            field.put("type", "integer");
            int min = Math.max(1, (int) field.get("minimum"));
            int max = (int) field.get("maximum");
            if ("perPage".equals(key)) max = Math.min(max, 20);
            McpArguments.expect(min <= max);
            field.put("minimum", min);
            field.put("maximum", max);
            if ("perPage".equals(key)) field.put("default", Math.clamp(5, min, max));
            return;
        }
        McpArguments.expect(("labels".equals(key) ? "array" : "string").equals(field.get("type")));
        var choices = choices(name, key);
        if (choices == null) return;
        var options = field.get("enum") instanceof List<?> remote ? remote.stream().filter(choices::contains).toList()
                : "method".equals(key) ? List.of("get") : choices;
        McpArguments.expect(!options.isEmpty());
        field.put("enum", options);
    }

    private static List<String> choices(String name, String key) {
        if ("method".equals(key)) return METHODS.get(name);
        return "list_pull_requests".equals(name) ? PR_OPTIONS.get(key) : null;
    }

    /** 旧快照可能含其他工具的字段或方法。在注入仓库前再校验一次，不能靠客户端隐藏选项控制调用。 */
    static void validate(String name, Map<String, Object> args) {
        for (var entry : args.entrySet()) {
            var key = entry.getKey();
            var options = choices(name, key);
            var value = entry.getValue();
            boolean validType = INTEGERS.contains(key) ? value instanceof Integer
                    : "labels".equals(key) ? value instanceof List<?> : value instanceof String;
            if (!validType || BOUND.contains(key) || !FIELDS.get(name).contains(key)
                    || options != null && !options.contains(value)) {
                throw new BusinessException(400, "该 GitHub 工具不支持此参数或读取方式");
            }
        }
        if (NUMBERS.containsKey(name) && (!(args.get(NUMBERS.get(name)) instanceof Integer number)
                || number < 1 || !args.containsKey("method"))) {
            throw new BusinessException(400, "请填写读取方式和有效编号");
        }
        if ("list_commits".equals(name)) validateDates(args);
    }

    /** 时间必须携带时区。按实际时刻比较，避免不同时区的字符串排序造成误判。 */
    private static void validateDates(Map<String, Object> args) {
        try {
            var since = args.containsKey("since") ? OffsetDateTime.parse((String) args.get("since")) : null;
            var until = args.containsKey("until") ? OffsetDateTime.parse((String) args.get("until")) : null;
            if (since != null && until != null && since.isAfter(until)) {
                throw new BusinessException(400, "提交起始时间不能晚于截止时间");
            }
        } catch (DateTimeParseException invalid) {
            throw new BusinessException(400, "请填写包含时区的提交时间，例如 2026-01-01T00:00:00Z");
        }
    }
}
