package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 按官方只读 PR 和仓库提交的不同契约构造样本，不连接 GitHub。 */
class GitHubMcpInputsTest {
    private static final GitHubMcpAdapter GITHUB = new GitHubMcpAdapter();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PULLS = """
            {"name":"list_pull_requests","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
             "required":["owner","repo"],"properties":{"owner":{"type":"string"},"repo":{"type":"string"},
             "base":{"type":"string"},"head":{"type":"string"},"state":{"type":"string","enum":["all","open","unknown"]},
             "direction":{"type":"string"},"sort":{"type":"string"},"page":{"type":"number"},
             "perPage":{"type":"number","maximum":3},"author":{"type":"string"}}}}
            """;
    private static final String DETAIL = """
            {"name":"pull_request_read","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
             "required":["owner","repo","method","pullNumber"],"properties":{"owner":{"type":"string"},
             "repo":{"type":"string"},"pullNumber":{"type":"number"},"page":{"type":"number"},"perPage":{"type":"number"},
             "method":{"type":"string","enum":["get","get_files","get_commits","get_reviews","get_comments","get_labels","get_diff"]},
             "after":{"type":"string"},"issue_number":{"type":"integer"}}}}
            """;
    private static final String COMMITS = """
            {"name":"list_commits","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
             "required":["owner","repo"],"properties":{"owner":{"type":"string"},"repo":{"type":"string"},
             "author":{"type":"string"},"path":{"type":"string"},"sha":{"type":"string"},"since":{"type":"string"},
             "until":{"type":"string"},"page":{"type":"integer"},"perPage":{"type":"number"},"pullNumber":{"type":"number"}}}}
            """;

    private static Tool bound(String json) {
        var tool = McpTools.inspect(JSON.readTree(json), false, GITHUB);
        assertTrue(tool.allowed());
        return new Tool(tool.name(), tool.title(), null, tool.fingerprint(),
                new Form(true, tool.form().schema(), "acme/demo", "mcp_test"));
    }

    @Test
    void listUsesOnlyAdvertisedFiltersAndLocalPaginationLimits() {
        var pulls = bound(PULLS);
        var filters = Map.<String, Object>of("state", "all", "head", "acme:topic", "base", "main", "sort", "updated", "direction", "desc");
        var args = McpArguments.validate(GITHUB, pulls, filters);
        assertTrue(args.entrySet().containsAll(filters.entrySet()));
        assertEquals(3, args.get("perPage"));
        assertEquals("acme", args.get("owner"));
        assertEquals("demo", args.get("repo"));
        for (String key : List.of("owner", "repo", "author", "state", "sort", "direction")) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, pulls, Map.of(key, "unknown")));
        }
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, pulls, Map.of("state", "closed")));
        assertFalse(McpTools.inspect(JSON.readTree(PULLS.replace("list_pull_requests", "create_pull_request")), false, GITHUB).allowed());
    }

    @Test
    void detailRequiresPositiveNumberAndPrSpecificMethod() {
        var detail = bound(DETAIL);
        var schema = AgentJson.write(detail.form().schema());
        for (String key : List.of("get_labels", "get_diff", "after", "issue_number")) assertFalse(schema.contains(key));
        for (String method : List.of("get", "get_files", "get_commits", "get_reviews", "get_comments")) {
            var args = McpArguments.validate(GITHUB, detail, Map.of("method", method, "pullNumber", 42.0));
            assertEquals(42, args.get("pullNumber"));
            assertEquals(5, args.get("perPage"));
            assertEquals(method, args.get("method"));
        }
        for (Object number : List.of(0, -1, 1.1, "42", true)) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, detail, Map.of("method", "get", "pullNumber", number)));
        }
        for (String method : List.of("get_labels", "get_diff", "merge")) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, detail, Map.of("method", method, "pullNumber", 42)));
        }
        for (String invalid : List.of(DETAIL.replace(",\"pullNumber\"]", "]"), DETAIL.replace("\"method\",", ""),
                DETAIL.replace("\"pullNumber\":{\"type\":\"number\"", "\"pullNumber\":{\"type\":\"string\""),
                DETAIL.replace("\"pullNumber\"]", "\"pullNumber\",\"after\"]"))) {
            assertFalse(McpTools.inspect(JSON.readTree(invalid), false, GITHUB).allowed());
        }
    }

    @Test
    void repositoryCommitsValidateTimeWindowAndCannotSelectAPullRequest() {
        var commits = bound(COMMITS);
        var filters = Map.<String, Object>of("sha", "main", "path", "src/lib", "author", "user", "page", 2,
                "since", "2026-12-20T09:00:00+08:00", "until", "2026-12-20T02:00:00Z");
        var args = McpArguments.validate(GITHUB, commits, filters);
        assertTrue(args.entrySet().containsAll(filters.entrySet()));
        assertEquals(5, args.get("perPage"));
        for (String key : List.of("pullNumber", "perPage", "page")) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, commits, Map.of(key, 0)));
        }
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, commits, Map.of("pullNumber", 42)));
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, commits, Map.of("since", "2026-12-20")));
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, commits,
                Map.of("since", "2026-12-20T00:00:00Z", "until", "2026-12-20T07:00:00+08:00")));
    }

    /** 模拟旧版过宽快照，不能因此接受跨工具的字段、方法或缺失编号。 */
    @Test
    void legacyFormsCannotRelaxCurrentLimits() {
        assertThrows(BusinessException.class, () -> GitHubMcpInputs.validate("list_commits", Map.of("pullNumber", 42)));
        assertThrows(BusinessException.class, () -> GitHubMcpInputs.validate("list_commits", Map.of("since", true)));
        assertThrows(BusinessException.class, () -> GitHubMcpInputs.validate("pull_request_read", Map.of("method", "get")));
        assertThrows(BusinessException.class, () -> GitHubMcpInputs.validate("issue_read", Map.of("issue_number", 42, "method", "get_commits")));
        assertThrows(BusinessException.class, () -> GitHubMcpInputs.validate("pull_request_read", Map.of("pullNumber", 42, "method", "get_labels")));
    }

    /** PR 提交的 message 在顶层，仓库提交则嵌套在 commit 内。两种传输都需过滤邮件、签名和补丁。 */
    @Test
    void bothCommitShapesKeepAttributionWithoutPrivateFields() {
        var dataset = List.of(
                Map.of("sha", "abcd", "message", "PR subject", "author", Map.of("name", "Alice", "email", "private")),
                Map.of("sha", "1234", "commit", Map.of("message", "repo subject", "signature", "private"), "patch", "private"));
        var structured = JSON.valueToTree(Map.of("structuredContent", dataset));
        var text = JSON.valueToTree(Map.of("content", List.of(Map.of("type", "text", "text", AgentJson.write(dataset)))));
        var result = McpResult.render(structured, GITHUB, "unused");
        assertEquals(result, McpResult.render(text, GITHUB, "unused"));
        for (String field : List.of("abcd", "1234", "Alice", "PR subject", "repo subject")) assertTrue(result.contains(field));
        assertFalse(result.contains("private"));
    }
}
