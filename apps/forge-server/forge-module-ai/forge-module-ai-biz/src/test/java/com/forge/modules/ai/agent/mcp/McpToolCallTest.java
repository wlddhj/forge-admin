package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import okhttp3.Call;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 仿真 GitHub 只读服务。测试协议、仓库范围和不可信响应，绝不发送真实令牌。 */
class McpToolCallTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URL = "https://api.githubcopilot.com/mcp/x/issues/readonly";
    private static final McpAdapter GITHUB = McpAdapters.resolve(URL);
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
        var item = McpTools.inspect(JSON.readTree(json), false, GITHUB);
        assertTrue(item.allowed());
        var form = new Form(true, item.form().schema(), "octocat/Hello-World", "mcp_test");
        return new Tool(item.name(), item.title(), null, item.fingerprint(), form);
    }

    /** 两种不同核验主机共用同一错误处理。提示不能引用服务地址、项目路径或第三方错误正文。 */
    @Test
    void diagnosticsUseOnlyTheHostOfTheActualVerificationRequest() {
        var other = new McpAdapter.Verification(URI.create("https://verify.example.org/repositories/private-name"),
                "application/json", metadata -> 42L);
        for (var target : List.of(other, GITHUB.verification("org/private-name"))) {
            var host = McpTransport.verificationRequest(target, null).url().host();
            for (var reason : List.of(McpFailure.Reason.ADDRESS, McpFailure.Reason.LIMITED, McpFailure.Reason.TIMEOUT,
                    McpFailure.Reason.DENIED, McpFailure.Reason.UNAVAILABLE, McpFailure.Reason.INVALID)) {
                var failure = new McpFailure(reason).duringVerification(target, false);
                assertEquals(reason, failure.reason);
                String message = failure.verificationMessage();
                assertTrue(message.contains(host));
                assertFalse(message.contains("private-name") || message.contains("://") || message.contains("api.githubcopilot.com"));
                if (target == other) assertFalse(message.contains("github"));
            }
        }
        for (String url : List.of("http://verify.example.org/repos", "https://user@verify.example.org/repos",
                "https://verify.example.org/repos?token=hidden", "https://127.0.0.1/repos")) {
            assertThrows(McpFailure.class, () -> new McpAdapter.Verification(URI.create(url), "application/json", data -> 1L));
        }
    }

    /** 只有精确匹配的受信地址可获得专用请求头、额度、仓库绑定及免审批资格。 */
    @Test
    void adapterResolutionSeparatesGenericServicesAndLegacySnapshots() {
        assertEquals(GITHUB, McpAdapters.resolve("https://API.GITHUBCOPILOT.COM:443/mcp"));
        assertEquals("github", GITHUB.id());
        assertEquals(Map.of("X-MCP-Readonly", "true"), GITHUB.requestHeaders());
        assertEquals(512 * 1024, GITHUB.maxResponseBytes());
        var tool = bound(ISSUES);
        for (String url : List.of("https://api.githubcopilot.com.test.org/mcp", "https://api.githubcopilot.com:8443/mcp",
                "https://other.org/api.githubcopilot.com", "http://api.githubcopilot.com/mcp", "https://api.github.com/mcp")) {
            var adapter = McpAdapters.resolve(url);
            assertEquals("generic", adapter.id());
            assertTrue(adapter.requestHeaders().isEmpty());
            assertEquals(64 * 1024, adapter.maxResponseBytes());
            assertEquals(6, adapter.defaultTimeoutSeconds());
            assertFalse(adapter.accepts(tool));
            assertFalse(adapter.supportsPublicRead(tool));
            assertThrows(McpFailure.class, () -> adapter.verification("org/repo"));
            assertThrows(BusinessException.class, () -> McpArguments.validate(adapter, tool, Map.of()));
            assertFalse(McpTools.inspect(JSON.readTree(ISSUES), false, adapter).allowed());
        }
        var stale = new Tool(tool.name(), tool.title(), null, tool.fingerprint(),
                new Form(false, tool.form().schema(), "org/repo", "old"));
        assertFalse(GITHUB.accepts(stale));
        assertFalse(GITHUB.supportsPublicRead(stale));
    }

    /** 新服务的元数据契约由自身定义，通用客户端只负责严格 JSON 和正整数编号检查。 */
    @Test
    void anotherProviderCanUseItsOwnMetadataContract() {
        var transport = mock(McpTransport.class);
        var client = new McpClient(transport);
        var target = new McpAdapter.Verification(URI.create("https://verify.example.org/project/org/project"),
                "application/json", data -> data.path("projectId").longValue());
        when(transport.metadata(target, null, 123L)).thenReturn("{\"projectId\":12}", "{\"projectId\":0}", "null");
        assertEquals(12L, client.publicRepositoryId(target, null, 123L));
        assertThrows(McpFailure.class, () -> client.publicRepositoryId(target, null, 123L));
        assertThrows(McpFailure.class, () -> client.publicRepositoryId(target, null, 123L));
    }

    /** 历史库内的表单结构和字段保持原样，新管理端的适配标识不能写入旧快照。 */
    @Test
    void legacyFormRetainsItsWireFormatAndCannotBeUsedAcrossAdapters() {
        String stored = """
                {"github":true,"schema":{"properties":{},"required":[]},"repository":"org/project","agentCode":"mcp_old"}
                """;
        var form = AgentJson.readCommand(stored, Form.class);
        assertEquals(JSON.readTree(stored), JSON.readTree(AgentJson.write(form)));
        var tool = new Tool("list_issues", "Issue 列表", null, "prior", form);
        assertTrue(GITHUB.accepts(tool));
        assertFalse(McpAdapters.GENERIC.accepts(tool));
        assertFalse(McpAdapters.GENERIC.accepts(new Tool("list_tasks", "查询", null, "prior", form)));
        assertFalse(form.bind(null, null).unscoped());
    }

    /** 通用服务保留自己的数据字段，也必须脱敏其他厂商的令牌。 */
    @Test
    void genericProjectionDoesNotInheritGitHubFieldsOrLeakTokens() {
        var data = JSON.valueToTree(Map.of("structuredContent", Map.of("other", "ghp_example github_pat_example")));
        var result = McpResult.render(data, McpAdapters.GENERIC, "fixture");
        assertTrue(result.contains("other"));
        assertFalse(result.contains("example"));
        assertEquals("{}", McpResult.render(data, GITHUB, "fixture"));
    }

    /** 核验请求与 MCP 通道分开构建。只发固定地址、公开仓库路径和四个非敏感头。 */
    @Test
    void anonymousLookupNeverIncludesMcpCredentialsOrArguments() {
        var request = McpTransport.verificationRequest(GITHUB.verification("octocat/Hello-World"), null);
        assertEquals("GET", request.method());
        assertEquals("https://api.github.com/repos/octocat/Hello-World", request.url().toString());
        assertNull(request.body());
        assertEquals(Set.of("Accept", "Accept-Encoding", "User-Agent", "Cache-Control"), request.headers().names());
        for (String invalid : List.of("org/..", "org/repo?a=b", "org/repo/other", "other.example/path#part")) {
            assertThrows(BusinessException.class, () -> GITHUB.verification(invalid));
        }
    }

    /** 拒绝跟随仓库重定向、过大响应和限流页面，避免用错误内容确认仓库公开。 */
    @Test
    void repositoryLookupRejectsRedirectsRateLimitsAndInvalidResponses() throws IOException {
        var response = new Response.Builder().request(McpTransport.verificationRequest(GITHUB.verification("org/repo"), null))
                .protocol(Protocol.HTTP_1_1).message("test").header("Content-Type", "application/json; charset=utf-8")
                .body(ResponseBody.create("{}", null));
        for (int status : List.of(301, 307, 401, 403, 404, 500)) {
            assertEquals(McpFailure.Reason.DENIED, assertThrows(McpFailure.class,
                    () -> McpTransport.readMetadata(response.code(status).build())).reason);
        }
        response.header("X-RateLimit-Remaining", "0");
        for (int status : List.of(403, 429)) {
            assertEquals(McpFailure.Reason.LIMITED, assertThrows(McpFailure.class,
                    () -> McpTransport.readMetadata(response.code(status).build())).reason);
        }
        assertEquals("{}", McpTransport.readMetadata(response.code(200).build()));
        response.header("Content-Type", "text/html").body(ResponseBody.create("{}", null));
        assertThrows(McpFailure.class, () -> McpTransport.readMetadata(response.build()));
        response.header("Content-Type", "application/json").body(ResponseBody.create(" ".repeat(McpTransport.MAX_BYTES + 1), null));
        assertEquals(McpFailure.Reason.TOO_LARGE, assertThrows(McpFailure.class,
                () -> McpTransport.readMetadata(response.build())).reason);
    }

    /** 本地超时仅记录当次生效的时限，整轮预算已经耗尽时无需解析域名。 */
    @Test
    void verificationTimeoutReportsEffectiveBudgetWithoutRequestData() {
        var target = GITHUB.verification("org/private-name");
        var cap = Duration.ofSeconds(5);
        var full = McpFailure.verificationTimeout(cap, cap.toNanos()).duringVerification(target, true);
        assertEquals("仓库核验超时（单次核验上限 5 秒）", full.timeoutDetail);
        assertTrue(full.verificationMessage().contains(full.timeoutDetail));
        assertFalse(full.verificationMessage().contains("private-name"));
        var shortBudget = McpFailure.verificationTimeout(cap, 350_000_001L);
        assertEquals("仓库核验超时（核验开始时整轮剩余 351 毫秒）", shortBudget.timeoutDetail);
        try (var transport = new McpTransport()) {
            var expired = assertThrows(McpFailure.class,
                    () -> transport.metadata(target, null, System.nanoTime() - 1));
            assertEquals(McpFailure.Reason.TIMEOUT, expired.reason);
            assertEquals("仓库核验超时（核验开始时整轮剩余 0 毫秒）", expired.timeoutDetail);
        }
    }

    /** 分阶段模拟一次核验，等待响应头不能提前算成读正文。另一轮的时限与网络事件完全独立。 */
    @Test
    void verificationTimeoutOnlyReportsObservedNetworkPhases() {
        var cap = Duration.ofSeconds(5);
        var before = new McpVerificationTiming();
        var after = new McpVerificationTiming();
        var address = InetSocketAddress.createUnresolved("fixture.invalid", 443);
        var call = mock(Call.class);
        before.connectStart(call, address, Proxy.NO_PROXY);
        assertTrue(before.detail().matches("，TCP 连接 [0-9]+ ms"));
        before.secureConnectStart(call);
        assertTrue(before.detail().matches("，TCP 连接 [0-9]+ ms，TLS 握手 [0-9]+ ms"));
        var request = McpTransport.verificationRequest(GITHUB.verification("org/private-name"), "fixture-token");
        before.secureConnectEnd(call, null);
        before.requestHeadersEnd(call, request);
        before.responseHeadersStart(call);
        var waiting = McpFailure.verificationTimeout(cap, cap.toNanos(), before);
        assertTrue(waiting.timeoutDetail.matches("仓库核验超时（单次核验上限 5 秒，TCP 连接 [0-9]+ ms，TLS 握手 [0-9]+ ms，"
                + "发送请求 [0-9]+ ms，等待响应头 [0-9]+ ms）"));
        assertEquals("", after.detail());

        var response = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .header("X-Fixture", "private-response").code(200).message("ok").build();
        before.responseHeadersEnd(call, response);
        var reading = McpFailure.verificationTimeout(cap, 350_000_001L, before);
        assertTrue(reading.timeoutDetail.contains("整轮剩余 351 毫秒"));
        assertTrue(reading.timeoutDetail.contains("读取响应体"));
        assertTrue(reading.timeoutDetail.length() <= 128);
        assertFalse(reading.timeoutDetail.contains("private") || reading.timeoutDetail.contains("fixture"));
        assertFalse(waiting.timeoutDetail.contains("读取响应体"));
    }

    /** 远端超时响应不能记成权限不足，也不能把响应正文写入诊断。 */
    @ParameterizedTest
    @ValueSource(ints = {408, 504})
    void verificationGatewayTimeoutIsDistinctFromAccessDenial(int status) {
        var target = GITHUB.verification("org/private-name");
        try (var response = new Response.Builder().request(McpTransport.verificationRequest(target, "test-token"))
                .protocol(Protocol.HTTP_1_1).code(status).message("test").body(ResponseBody.create("private-body", null)).build()) {
            var failure = assertThrows(McpFailure.class, () -> McpTransport.readMetadata(response));
            assertEquals(McpFailure.Reason.TIMEOUT, failure.reason);
            assertEquals("仓库核验服务返回超时响应", failure.timeoutDetail);
            assertEquals("api.github.com 仓库核验服务返回超时响应，请稍后重试",
                    failure.duringVerification(target, true).verificationMessage());
        }
    }

    /** 即使提供令牌也不能向未声明接收方或相似域名发送。核验不复用 MCP 会话与协议头。 */
    @Test
    void authenticatedLookupOnlyAddsBearerToTheTrustedMetadataHost() {
        var target = GITHUB.verification("org/repo");
        var request = McpTransport.verificationRequest(target, "test-service-token");
        assertEquals("GET", request.method());
        assertEquals("https://api.github.com/repos/org/repo", request.url().toString());
        assertEquals("Bearer test-service-token", request.header("Authorization"));
        assertEquals(Set.of("Accept", "Accept-Encoding", "User-Agent", "Cache-Control", "Authorization"),
                request.headers().names());
        assertNull(request.body());
        assertNull(McpTransport.verificationRequest(target, null).header("Authorization"));
        assertThrows(McpFailure.class, () -> McpTransport.verificationRequest(target, "bad token"));
        var other = URI.create("https://api.github.com.example/repos/org/repo");
        var anonymous = new McpAdapter.Verification(other, "application/json", data -> 1L);
        assertThrows(McpFailure.class, () -> McpTransport.verificationRequest(anonymous, "test-service-token"));
        assertThrows(McpFailure.class, () -> new McpAdapter.Verification(other, "application/json",
                data -> 1L, GITHUB.verificationHost()));
        assertNull(McpAdapters.resolve("https://api.githubcopilot.com.example/mcp").verificationHost());
    }

    /** 认证失败与限流分开提示。错误仅可包含域名和本地转换的日期，严禁泄露响应内容。 */
    @Test
    void authenticatedLookupExplainsRejectionAndRateLimitWithoutEchoingSecrets() {
        var target = GITHUB.verification("org/private-name");
        var builder = new Response.Builder().request(McpTransport.verificationRequest(target, "test-service-token"))
                .protocol(Protocol.HTTP_1_1).message("untrusted");
        for (int status : List.of(401, 403)) {
            var denied = assertThrows(McpFailure.class, () -> McpTransport.readMetadata(builder.code(status).build()));
            assertEquals(McpFailure.Reason.CREDENTIAL, denied.reason);
            var message = denied.duringVerification(target, true).verificationMessage();
            assertTrue(message.contains("api.github.com") && message.contains("令牌"));
            assertFalse(message.contains("private-name") || message.contains("test-service-token"));
        }
        builder.header("Retry-After", "90");
        var limited = assertThrows(McpFailure.class, () -> McpTransport.readMetadata(builder.code(403).build()));
        assertEquals(McpFailure.Reason.LIMITED, limited.reason);
        assertTrue(limited.duringVerification(target, true).verificationMessage().contains("北京时间"));
        builder.header("Retry-After", "untrusted").header("X-RateLimit-Remaining", "0")
                .header("X-RateLimit-Reset", "9999999999999999999999999");
        var invalid = assertThrows(McpFailure.class, () -> McpTransport.readMetadata(builder.code(429).build()));
        assertEquals("api.github.com 认证仓库核验已限流，请稍后重试", invalid.duringVerification(target, true).verificationMessage());
    }

    /** 次级限流优先使用重试间隔，只有主额度耗尽才参考 UTC 重置秒数。 */
    @Test
    void verificationRetryTimeAcceptsSecondsOrHttpDateButIgnoresStaleAndInvalidHeaders() {
        Instant now = Instant.parse("2026-12-18T09:30:00Z");
        var target = GITHUB.verification("org/repo");
        var response = new Response.Builder().request(McpTransport.verificationRequest(target, null))
                .protocol(Protocol.HTTP_1_1).code(403).message("limited")
                .header("X-RateLimit-Reset", "1797586838");
        assertNull(McpTransport.retryAt(response.build(), now));
        response.header("X-RateLimit-Remaining", "0");
        var at = McpTransport.retryAt(response.build(), now);
        assertEquals(Instant.parse("2026-12-18T09:40:38Z"), at);
        assertTrue(McpFailure.limited(at).duringVerification(target, false).verificationMessage()
                .contains("北京时间 2026-12-18 17:40:38"));
        assertEquals(now.plusSeconds(35), McpTransport.retryAt(response.header("Retry-After", "35").build(), now));
        assertEquals(now.plusSeconds(95), McpTransport.retryAt(response.header("Retry-After",
                "Fri, 18 Dec 2026 09:31:35 GMT").build(), now));
        assertEquals(at, McpTransport.retryAt(response.header("Retry-After", "abc").build(), now));
        assertNull(McpTransport.retryAt(response.header("X-RateLimit-Reset", "1").build(), now));
    }

    /** 匿名和认证响应均须同时匹配仓库名、编号和两项公开标记，拒绝缺项、类型强转及非官方服务。 */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "test-service-token")
    void publicReadRequiresUnambiguousGitHubMetadata(String token) {
        var transport = mock(McpTransport.class);
        var client = new McpClient(transport);
        var target = GITHUB.verification("octocat/Hello-World");
        String valid = """
                {"id":321,"full_name":"OctoCat/Hello-World","private":false,"visibility":"public"}
                """;
        when(transport.metadata(target, token, 123L)).thenReturn(valid);
        assertEquals(321L, client.publicRepositoryId(target, token, 123L));
        for (String invalid : List.of("{}", "not-json", valid + "{}", valid.replace("321", "0"),
                valid.replace("321", "\"321\""), valid.replace("321", "3.21"),
                valid.replace("false", "true"), valid.replace("false", "\"false\""),
                valid.replace("public", "internal"), valid.replace("visibility", "label"),
                valid.replace("OctoCat", "transfer"), valid.replace("321", "321,\"id\":123"))) {
            when(transport.metadata(target, token, 123L)).thenReturn(invalid);
            assertThrows(McpFailure.class, () -> client.publicRepositoryId(target, token, 123L));
        }
        assertTrue(GITHUB.supportsPublicRead(bound(DETAIL)));
        assertFalse(McpAdapters.resolve("https://api.githubcopilot.com.example/mcp").supportsPublicRead(bound(ISSUES)));
        assertFalse(McpAdapters.resolve("https://api.githubcopilot.com:444/mcp").supportsPublicRead(bound(ISSUES)));
        assertFalse(GITHUB.supportsPublicRead(new Tool("issue_write", "写入", null, "fake", bound(ISSUES).form())));
    }

    @Test
    void githubFieldsAreRestrictedAndCanNeverChangeRepository() {
        var list = bound(ISSUES);
        assertFalse(AgentJson.write(list).contains("远端说明"));
        assertFalse(AgentJson.write(list).contains("field_filters"));
        assertEquals(Map.of("owner", "octocat", "repo", "Hello-World", "labels", List.of("bug"), "perPage", 5),
                McpArguments.validate(GITHUB, list, Map.of("labels", List.of("bug"))));
        for (String invalid : List.of("repo", "owner", "url", "after2", "field_filters", "state", "labels")) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, list, Map.of(invalid, "invalid")));
        }
        for (Object invalid : List.of(0, -2, 21, 1.5, "3", true, List.of(), Long.MAX_VALUE)) {
            assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, list, Map.of("perPage", invalid)));
        }
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, list, Map.of("labels", List.of(3))));
        var detail = bound(DETAIL);
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, detail, Map.of("method", "get")));
        assertThrows(BusinessException.class, () -> McpArguments.validate(GITHUB, detail, Map.of("method", "get_parent", "issue_number", 2)));
        assertEquals(2, McpArguments.validate(GITHUB, detail, Map.of("method", "get", "issue_number", 2.0)).get("issue_number"));
        assertTrue(bound(DETAIL.replace("issue_read", "pull_request_read").replace("issue_number", "pullNumber")).allowed());
        for (String name : List.of("list_pull_requests", "list_commits")) assertTrue(bound(ISSUES.replace("list_issues", name)).allowed());
        assertFalse(McpTools.inspect(JSON.readTree(ISSUES.replace("list_issues", "search_issues")), false, GITHUB).allowed());
        assertFalse(McpTools.inspect(JSON.readTree(ISSUES.replace("\"owner\",\"repo\"", "\"owner\",\"repo\",\"field_filters\"")), false, GITHUB).allowed());
        assertEquals(McpAdapters.GENERIC, McpAdapters.resolve("https://api.githubcopilot.com.example.org/mcp"));
        assertFalse(McpTools.inspect(JSON.readTree(DETAIL), false, McpAdapters.GENERIC).allowed());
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
        assertEquals(Map.of("all", false, "offset", 0), McpArguments.validate(McpAdapters.GENERIC, tool, Map.of("all", false, "offset", 0)));
        assertThrows(BusinessException.class, () -> McpArguments.validate(McpAdapters.GENERIC, tool, Map.of("all", "false")));
        for (String invalid : List.of(query.replace("all", "apiKey"), query.replace("all", "constructor"),
                query.replace("integer", "object"), query.replace("query_count", "get_delete_task"),
                query.replace("query_count", "write_issue"), query.replace("true", "false"),
                query.replace("true", "true,\"destructiveHint\":true"))) {
            assertFalse(McpTools.inspect(JSON.readTree(invalid), false).allowed());
        }
        String legacy = """
                [{"name":"order_backlog_summary","title":"订单积压","reason":null,"fingerprint":"old"}]
                """;
        var old = new Row(1, "ERP", "ERP", "https://example.org/mcp", null, legacy, "[]", null, 1, null, null, false);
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
        var args = McpArguments.validate(GITHUB, expected, Map.of("state", "OPEN"));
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
        JsonNode response = JSON.valueToTree(Map.of("content", List.of(Map.of("type", "text",
                "text", "{\"title\":\"Example\",\"authorization\":\"private\",\"unrelated\":\"hidden\"}"),
                Map.of("type", "resource_link", "uri", "https://example.org"))));
        assertEquals("{\"title\":\"Example\"}", McpResult.render(response, GITHUB, "sample"));
        JsonNode large = JSON.valueToTree(Map.of("content", List.of(Map.of("type", "text", "text", "a".repeat(5000)))));
        assertTrue(McpResult.render(large, GITHUB, "sample").contains("已截断"));
        assertThrows(McpFailure.class, () -> McpResult.render(JSON.readTree("{\"content\":[]}"), GITHUB, "sample"));
    }
}
