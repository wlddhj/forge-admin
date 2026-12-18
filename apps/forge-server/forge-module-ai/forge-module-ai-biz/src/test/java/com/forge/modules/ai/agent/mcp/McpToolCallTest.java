package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 仿真 GitHub 只读服务。测试协议、仓库范围和不可信响应，绝不发送真实令牌。 */
class McpToolCallTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URL = "https://api.githubcopilot.com/mcp/x/issues/readonly";
    private static final String ISSUES = """
            {"name":"list_issues","description":"远端说明不可信","annotations":{"readOnlyHint":true},
             "inputSchema":{"type":"object","required":["owner","repo"],"properties":{
              "owner":{"type":"string"},"repo":{"type":"string"},"state":{"type":"string","enum":["OPEN","CLOSED"]},
              "labels":{"type":"array","items":{"type":"string"}},"after":{"type":"string"},"perPage":{"type":"number"},
              "field_filters":{"type":"array","items":{"type":"object"}}}}}
            """;
    private static final String DETAIL = """
            {"name":"issue_read","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
             "required":["owner","repo","method","issue_number"],"properties":{
             "owner":{"type":"string"},"repo":{"type":"string"},"issue_number":{"type":"number"},
             "method":{"type":"string","enum":["get","get_comments","get_parent","get_labels"]}}}}
            """;

    private static Tool bound(String json) {
        var item = McpTools.inspect(JSON.readTree(json), false, true);
        assertTrue(item.allowed());
        var form = new Form(true, item.form().schema(), "octocat/Hello-World", "mcp_test");
        return new Tool(item.name(), item.title(), null, item.fingerprint(), form);
    }

    @Test
    void githubFieldsAreRestrictedAndCanNeverChangeRepository() {
        var list = bound(ISSUES);
        assertFalse(AgentJson.write(list).contains("远端说明"));
        assertFalse(AgentJson.write(list).contains("field_filters"));
        assertEquals(Map.of("owner", "octocat", "repo", "Hello-World", "labels", List.of("bug"), "perPage", 5),
                McpArguments.validate(list, Map.of("labels", List.of("bug"))));
        for (String invalid : List.of("repo", "owner", "url", "after2", "field_filters", "state", "labels")) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(list, Map.of(invalid, "invalid")));
        }
        for (Object invalid : List.of(0, -2, 21, 1.5, "3", true, List.of(), Long.MAX_VALUE)) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(list, Map.of("perPage", invalid)));
        }
        assertThrows(BusinessException.class, () -> McpArguments.validate(list, Map.of("labels", List.of(3))));
        var detail = bound(DETAIL);
        assertThrows(BusinessException.class, () -> McpArguments.validate(detail, Map.of("method", "get")));
        assertThrows(BusinessException.class, () -> McpArguments.validate(detail, Map.of("method", "get_parent", "issue_number", 2)));
        assertEquals(2, McpArguments.validate(detail, Map.of("method", "get", "issue_number", 2.0)).get("issue_number"));
        assertTrue(bound(DETAIL.replace("issue_read", "pull_request_read").replace("issue_number", "pullNumber")).allowed());
        for (String name : List.of("list_pull_requests", "list_commits")) assertTrue(bound(ISSUES.replace("list_issues", name)).allowed());
        assertFalse(McpTools.inspect(JSON.readTree(ISSUES.replace("list_issues", "search_issues")), false, true).allowed());
        assertFalse(McpTools.inspect(JSON.readTree(ISSUES.replace("\"owner\",\"repo\"", "\"owner\",\"repo\",\"field_filters\"")), false, true).allowed());
        assertFalse(McpTools.github(URI.create("https://api.githubcopilot.com.example.org/mcp")));
        assertFalse(McpTools.inspect(JSON.readTree(DETAIL), false, false).allowed());
    }

    @Test
    void ordinaryReadOnlyServiceKeepsFalseAndZeroButNeverAcceptsSensitiveOrUnsupportedFields() {
        String query = """
                {"name":"query_count","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object",
                "properties":{"all":{"type":"boolean"},"offset":{"type":"integer","minimum":0}},
                "required":["all"]}}
                """;
        var tool = McpTools.inspect(JSON.readTree(query), false);
        assertTrue(tool.allowed());
        assertEquals(Map.of("all", false, "offset", 0), McpArguments.validate(tool, Map.of("all", false, "offset", 0)));
        assertThrows(BusinessException.class, () -> McpArguments.validate(tool, Map.of("all", "false")));
        for (String invalid : List.of(query.replace("all", "apiKey"), query.replace("all", "constructor"),
                query.replace("integer", "object"), query.replace("query_count", "get_delete_task"),
                query.replace("query_count", "write_issue"), query.replace("true", "false"),
                query.replace("true", "true,\"destructiveHint\":true"))) {
            assertFalse(McpTools.inspect(JSON.readTree(invalid), false).allowed());
        }
        String legacy = """
                [{"name":"order_backlog_summary","title":"订单积压","reason":null,"fingerprint":"old"}]
                """;
        var old = new Row(1, "ERP", "ERP", "https://example.org/mcp", null, legacy, "[]", null, 1, null);
        assertEquals(new Tool(McpTools.ORDERS, "订单积压", null, "old"), McpDirectory.tools(old).getFirst());
    }

    @Test
    void verifiesDiscoveryAgainBeforeSendingParametersAndStripsUntrustedOutput() {
        var transport = mock(McpTransport.class);
        var client = new McpClient(transport);
        var server = new Server(7L, "GH", "GitHub", null, URL);
        var calls = new AtomicInteger();
        var checks = new AtomicInteger();
        var expected = bound(ISSUES);
        var args = McpArguments.validate(expected, Map.of("state", "OPEN"));
        var demo = new McpDemo();
        McpTransport.Channel channel = new McpTransport.Channel() {
            @Override public void negotiated(String version) { assertEquals("2025-06-18", version); }
            @Override public String post(Map<String, Object> message) {
                Object result;
                if ("tools/list".equals(message.get("method"))) {
                    result = Map.of("tools", List.of(JSON.readTree(ISSUES), JSON.readTree(DETAIL)));
                } else if ("tools/call".equals(message.get("method"))) {
                    assertEquals(1, checks.get());
                    calls.incrementAndGet();
                    assertEquals(Map.of("name", "list_issues", "arguments", args), message.get("params"));
                    result = Map.of("content", List.of(), "structuredContent", Map.of("issues", List.of(
                            Map.of("number", 42, "title", "Bug fixture-key", "body", "ghp_example", "secret", "private"))));
                } else return demo.post(message).replace(McpTransport.VERSION, "2025-06-18");
                return AgentJson.write(Map.of("jsonrpc", "2.0", "id", message.get("id"), "result", result));
            }
        };
        when(transport.connect(eq(URI.create(URL)), eq("fixture-key"), eq(true), eq(20))).thenReturn(channel);
        var changed = bound(ISSUES.replace("CLOSED", "CLOSED_2"));
        assertThrows(McpFailure.class, () -> client.invoke(server, "fixture-key", changed, args, checks::incrementAndGet));
        assertEquals(0, checks.get());
        assertThrows(BusinessException.class, () -> client.invoke(server, "fixture-key", expected, args,
                () -> { throw new BusinessException(403, "撤权"); }));
        String output = client.invoke(server, "fixture-key", expected, args, checks::incrementAndGet);
        assertEquals(1, calls.get());
        assertTrue(output.contains("42") && output.contains("Bug"));
        for (String secret : List.of("private", "ghp_example", "fixture-key")) assertFalse(output.contains(secret));
    }

    @Test
    void textJsonAndPlainTextAreLimitedAndResourcesAreNeverLoaded() {
        var detail = bound(DETAIL);
        JsonNode response = JSON.valueToTree(Map.of("content", List.of(Map.of("type", "text",
                "text", "{\"title\":\"Example\",\"authorization\":\"private\",\"unrelated\":\"hidden\"}"),
                Map.of("type", "resource_link", "uri", "https://example.org"))));
        assertEquals("{\"title\":\"Example\"}", McpResult.render(response, detail, "sample"));
        JsonNode large = JSON.valueToTree(Map.of("content", List.of(Map.of("type", "text", "text", "a".repeat(5000)))));
        assertTrue(McpResult.render(large, detail, "sample").contains("已截断"));
        assertThrows(McpFailure.class, () -> McpResult.render(JSON.readTree("{\"content\":[]}"), detail, "sample"));
    }
}
