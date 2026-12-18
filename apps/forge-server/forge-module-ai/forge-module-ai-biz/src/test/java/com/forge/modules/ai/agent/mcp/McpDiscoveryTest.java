package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Save;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 所有服务都使用模拟协议或数字地址，不访问网络。 */
class McpDiscoveryTest {
    private final McpTransport network = mock(McpTransport.class);
    private final McpClient client = new McpClient(network);
    private final Server server = new Server(7L, "ORDERS", "订单", 11L, "https://service.example.com/mcp");

    @Test
    void emptyDeploymentFlagOnlyAllowsManagedServicesAndExplicitFalseStopsAllTraffic() {
        for (String flag : List.of("", "true", "false")) {
            var properties = new Binder(new MapConfigurationPropertySource(Map.of("forge.ai.mcp.enabled", flag)))
                    .bind("forge.ai.mcp", Bindable.of(McpProperties.class)).orElseGet(McpProperties::new);
            assertEquals("true".equals(flag), properties.isEnabled());
            assertEquals(!"false".equals(flag), properties.onlineAllowed());
        }
    }

    @Test
    void acceptsTheTokenOnlyOnInputAndKeepsItOutOfLogs() {
        var json = JsonMapper.builder().build();
        var request = json.readValue("""
                {"code":"ORDERS","name":"订单","endpoint":"https://service.example.com/mcp","token":"fixture-secret"}
                """, Save.class);
        assertEquals("fixture-secret", request.token());
        assertFalse(request.toString().contains("fixture-secret"));
        assertFalse(json.writeValueAsString(request).contains("token"));
    }

    @Test
    void demoNeedsNeitherRealCredentialsNorExternalCalls() {
        assertEquals(4, client.demoTools().size());
        assertEquals(3, client.demoTools().stream().filter(Tool::allowed).count());
        assertTrue(client.demo(McpTools.ORDERS).contains("28"));
        assertTrue(client.demo(McpTools.INVENTORY).contains("12"));
        assertTrue(client.demo(McpTools.RECEIPT).contains("已处理"));
        assertThrows(McpFailure.class, () -> client.demo("update_order"));
        verifyNoInteractions(network);
    }

    @Test
    void onlyExplicitlyReadOnlyKnownToolsMayRunAfterPaginatedDiscovery() {
        var sent = new ArrayList<Map<String, Object>>();
        var backend = new McpDemo();
        McpTransport.Channel channel = message -> {
            sent.add(message);
            return backend.post(message);
        };
        when(network.connect(eq(URI.create(server.endpoint())), eq("secret"), eq(true), eq(6))).thenReturn(channel);
        var catalog = client.probe(server, "secret");
        assertEquals(4, catalog.size());
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list", "tools/list"),
                sent.stream().map(m -> m.get("method")).toList());
        var checks = new AtomicInteger();
        var orders = catalog.get(1);
        assertTrue(client.report(server, "secret", orders, checks::incrementAndGet).contains("超期 3"));
        assertEquals(1, checks.get());
        assertEquals(Map.of("name", McpTools.ORDERS, "arguments", Map.of()), sent.getLast().get("params"));
        var stale = new Tool(orders.name(), orders.title(), null, "changed");
        assertThrows(McpFailure.class, () -> client.report(server, "secret", stale, checks::incrementAndGet));
        assertEquals(1, checks.get());
        assertEquals(1, sent.stream().filter(m -> "tools/call".equals(m.get("method"))).count());
    }

    @Test
    void objectKeyOrderDoesNotInvalidateAuthorization() {
        var json = JsonMapper.builder().build();
        var first = McpTools.inspect(json.readTree("""
                {"name":"order_backlog_summary","inputSchema":{"type":"object","properties":{}},
                 "annotations":{"readOnlyHint":true,"destructiveHint":false}}
                """), false);
        var second = McpTools.inspect(json.readTree("""
                {"name":"order_backlog_summary","inputSchema":{"properties":{},"type":"object"},
                 "annotations":{"destructiveHint":false,"readOnlyHint":true}}
                """), false);
        assertTrue(first.allowed());
        assertEquals(first, second);
    }

    @Test
    void rejectsAmbiguousOrEndlessDiscoveryAndUnusableOutput() {
        var demo = new McpDemo();
        McpTransport.Channel repeated = message -> {
            if (!"tools/list".equals(message.get("method"))) return demo.post(message);
            return AgentJson.write(Map.of("jsonrpc", "2.0", "id", message.get("id"),
                    "result", Map.of("tools", List.of(), "nextCursor", "same-cursor")));
        };
        when(network.connect(any(), any(), eq(true), eq(6))).thenReturn(repeated);
        assertThrows(McpFailure.class, () -> client.probe(server, "secret"));
        var json = JsonMapper.builder().build();
        for (String invalid : List.of("{\"pending\":1,\"overdue\":2}", "{\"pending\":-1,\"overdue\":0}",
                "{\"pending\":20000000000,\"overdue\":1}", "{\"pending\":\"12\",\"overdue\":0}",
                "{\"pending\":12,\"overdue\":0,\"note\":\"message\"}")) {
            assertThrows(McpFailure.class, () -> McpTools.summary(McpTools.ORDERS, json.readTree(invalid)));
        }
        JsonNode unknown = json.readTree("""
                {"name":"unknown","annotations":{"readOnlyHint":true},"inputSchema":{"type":"object"}}
                """);
        assertFalse(McpTools.inspect(unknown, true).allowed());
    }

    @Test
    void managedServiceCannotUsePrivateAddressesOrUrlCredentials() throws Exception {
        assertTrue(McpEndpoint.valid(server.endpoint()));
        for (String invalid : List.of("http://service.example.com", "https://localhost/mcp", "https://127.0.0.1/",
                "https://[::1]/", "https://user@service.example.com", "https://service.example.com:8080/",
                "https://example.com/../mcp", "https://example.com/%2e%2e/", "https://example.com/mcp?t=1")) {
            assertFalse(McpEndpoint.valid(invalid), invalid);
        }
        for (String address : List.of("0.0.0.0", "127.0.0.1", "169.254.169.254", "100.64.1.2", "172.16.1.1", "10.1.1.1",
                "192.168.2.1", "192.0.2.1", "224.0.0.1", "::1", "::ffff:127.0.0.1", "fd00::1", "fe80::1",
                "2001:db8::1", "2002:7f00:1::1", "64:ff9b::7f00:1")) {
            assertFalse(McpEndpoint.isPublic(InetAddress.getByName(address)), address);
        }
        assertTrue(McpEndpoint.isPublic(InetAddress.getByName("8.8.8.8")));
        assertTrue(McpEndpoint.isPublic(InetAddress.getByName("2606:4700:4700::1111")));
    }
}
