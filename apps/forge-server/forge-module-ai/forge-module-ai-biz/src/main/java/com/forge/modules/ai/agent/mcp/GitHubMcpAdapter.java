package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** GitHub 官方只读服务。仓库元数据接口独立于 MCP 地址，只有授权人明确同意后才能复用该服务令牌。 */
final class GitHubMcpAdapter extends McpAdapter {
    static final String HOST = "api.githubcopilot.com";
    private static final URI REPOSITORIES = URI.create("https://api.github.com/repos/");
    private static final Map<String, String> TITLES = Map.of(
            "list_issues", "Issue 列表", "issue_read", "Issue 详情",
            "list_pull_requests", "拉取请求列表", "pull_request_read", "拉取请求详情", "list_commits", "提交记录");
    private static final Set<String> INPUT = Set.of("owner", "repo", "issue_number", "pullNumber", "method",
            "state", "orderBy", "direction", "labels", "after", "page", "perPage", "sort", "since", "until",
            "sha", "author", "path", "base", "head");
    private static final Set<String> BOUND = Set.of("owner", "repo");
    private static final Set<String> INTEGERS = Set.of("issue_number", "pullNumber", "page", "perPage");
    private static final Set<String> METHODS = Set.of("get", "get_comments", "get_labels", "get_reviews", "get_files", "get_commits");
    private static final Set<String> OUTPUT = Set.of("issues", "issue", "items", "result", "results", "nodes",
            "totalCount", "total_count", "pageInfo", "hasNextPage", "endCursor", "number", "title", "state", "body",
            "created_at", "updated_at", "closed_at", "merged_at", "user", "login", "labels", "assignees", "name",
            "comments", "files", "filename", "path", "status", "additions", "deletions", "reviews", "message",
            "pull_requests", "pullRequests", "pull_request", "pullRequest", "author", "committer", "date", "commit",
            "commits", "sha", "head", "base", "ref", "draft", "merged", "html_url", "url", "id", "text", "data");
    private static final Pattern TOKEN = Pattern.compile("(?i)(?:github_pat_|gh[pousr]_)[\\w.+/=-]+");

    @Override String id() { return "github"; }
    @Override int defaultTimeoutSeconds() { return 20; }
    // 官方工具发现返回完整输出 Schema，保留原有较大的整轮限额。
    @Override int maxResponseBytes() { return 512 * 1024; }
    @Override Map<String, String> requestHeaders() { return Map.of("X-MCP-Readonly", "true"); }
    @Override Map<String, String> tools() { return TITLES; }
    @Override String title(String name) { return TITLES.getOrDefault(name, "其他 GitHub 工具"); }
    @Override String rejection(String name) {
        return TITLES.containsKey(name) ? null : "暂未适配此 GitHub 工具，请选择仓库范围内的查询";
    }

    @Override Form form(JsonNode schema) {
        return new Form(true, McpArguments.compile(schema, INPUT, BOUND, GitHubMcpAdapter::narrow), null, null);
    }

    /** 按本地只读契约收窄数值和方法，不信任远端新增的方法、分页上限或默认值。 */
    private static void narrow(String key, Map<String, Object> field) {
        if (INTEGERS.contains(key)) {
            McpArguments.expect(Set.of("integer", "number").contains(field.get("type")));
            field.put("type", "integer");
            int min = Math.max(1, (int) field.get("minimum"));
            int max = (int) field.get("maximum");
            if ("perPage".equals(key)) {
                max = Math.min(max, 20);
                field.put("default", 5);
            }
            McpArguments.expect(min <= max);
            field.put("minimum", min);
            field.put("maximum", max);
        } else if ("method".equals(key)) {
            McpArguments.expect("string".equals(field.get("type")));
            var methods = field.get("enum") instanceof List<?> options
                    ? options.stream().filter(METHODS::contains).toList() : List.of("get");
            McpArguments.expect(!methods.isEmpty());
            field.put("enum", methods);
        }
    }

    @Override boolean accepts(Tool tool) {
        return tool != null && tool.allowed() && tool.form() != null && tool.form().github() && TITLES.containsKey(tool.name());
    }

    @Override boolean repositoryRead(Tool tool) { return accepts(tool); }
    @Override boolean supportsPublicRead(Tool tool) { return repositoryRead(tool); }

    @Override String repository(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9][a-zA-Z0-9-]{0,38}/[a-zA-Z0-9_.-]{1,100}")
                || value.endsWith("/.") || value.endsWith("/..")) {
            throw new BusinessException(400, "请填写授权仓库，格式为 owner/repo");
        }
        return value;
    }

    /** 用户和模型均不能改变仓库。两个路径段从已校验的授权快照注入。 */
    @Override void inject(Form form, Map<String, Object> arguments) {
        var parts = repository(form.repository()).split("/");
        arguments.put("owner", parts[0]);
        arguments.put("repo", parts[1]);
    }

    @Override String verificationHost() { return REPOSITORIES.getHost(); }

    @Override Verification verification(String repository) {
        String repo = repository(repository);
        return new Verification(REPOSITORIES.resolve(repo), "application/vnd.github+json",
                data -> identify(repo, data), verificationHost());
    }

    /** 明确校验仓库全名、两个公开标记和正整数编号。不可用、同名重建或转私有不能继承原授权。 */
    private static long identify(String repository, JsonNode data) {
        var id = data.path("id");
        var hidden = data.path("private");
        if (id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > 0
                && repository.equalsIgnoreCase(data.path("full_name").stringValue())
                && hidden.isBoolean() && !hidden.booleanValue()
                && "public".equals(data.path("visibility").stringValue())) return id.longValue();
        throw new McpFailure(McpFailure.Reason.DENIED);
    }

    @Override boolean includesResultField(String key) { return OUTPUT.contains(key); }
    @Override String redact(String text) { return TOKEN.matcher(text).replaceAll("[已隐藏]"); }
    @Override String source(Form form, String title) { return "GitHub · " + form.repository(); }
}
