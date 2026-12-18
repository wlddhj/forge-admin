package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.agent.mcp.McpTransport.Channel;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 协议发现与调用。每次业务请求都核对实时目录，拒绝指纹漂移和服务端追加的未授权能力。 */
@Component
@RequiredArgsConstructor
class McpClient {
    private final McpTransport transport;

    /** 仅明确公开且全名相符的 GitHub 仓库返回稳定编号。不可用、转私有或响应含糊时拒绝免审批。 */
    long publicRepositoryId(String repository, long deadline) {
        try {
            var data = AgentJson.readCommand(transport.repositoryMetadata(repository, deadline), JsonNode.class);
            var id = data.path("id");
            var hidden = data.path("private");
            if (id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > 0
                    && repository.equalsIgnoreCase(data.path("full_name").stringValue())
                    && hidden.isBoolean() && !hidden.booleanValue()
                    && "public".equals(data.path("visibility").stringValue())) {
                return id.longValue();
            }
        } catch (JacksonException invalid) {
            throw new McpFailure(Reason.INVALID);
        }
        throw new McpFailure(Reason.DENIED);
    }

    /** 测试只握手和分页发现，绝不发送 tools/call。 */
    List<Tool> probe(Server server, String token) {
        try (var channel = open(server, token, true)) {
            return discover(channel, server.callbackId() != null, McpTools.github(URI.create(server.endpoint()))).tools();
        }
    }

    /** 预置服务保留专用回执的旧契约，不能意外扩展为汇总工具。 */
    Receipt lookup(Server server, String token, String digest, Runnable recheck) {
        try (var channel = open(server, token, false)) {
            return receipt(channel, null, digest, recheck);
        }
    }

    /** 在线服务使用经过 DNS 检查的连接和已授权版本。 */
    Receipt lookupManaged(Server server, String token, Tool expected, String digest, Runnable recheck) {
        try (var channel = open(server, token, true)) {
            return receipt(channel, expected, digest, recheck);
        }
    }

    /** 业务汇总只支持已授权的固定无参工具。 */
    String report(Server server, String token, Tool expected, Runnable recheck) {
        try (var channel = open(server, token, true)) {
            return report(channel, expected, recheck);
        }
    }

    private Channel open(Server server, String token, boolean managed) {
        return transport.connect(URI.create(server.endpoint()), token, managed, server.effectiveTimeoutSeconds());
    }

    /** 调试和 Agent 共用同一受限调用。真实参数在本地审核后提交，远端报错原文不可透传。 */
    String invoke(Server server, String token, Tool expected, Map<String, Object> args, Runnable recheck) {
        try (var channel = open(server, token, true)) {
            var listing = discover(channel, server.callbackId() != null, McpTools.github(URI.create(server.endpoint())));
            var result = invoke(channel, listing, expected.name(), expected, args, recheck);
            return McpResult.render(result, expected, token);
        }
    }

    /** 离线演示复用真实分页发现、调用校验和本地结果解析，但无网络地址和令牌。 */
    List<Tool> demoTools() { return discover(new McpDemo(), true).tools(); }

    String demo(String name) {
        var tool = demoTools().stream().filter(t -> t.name().equals(name) && t.allowed()).findFirst()
                .orElseThrow(() -> new McpFailure(Reason.DENIED));
        return McpTools.RECEIPT.equals(name)
                ? receipt(new McpDemo(), tool, "0".repeat(64), () -> {}).message()
                : report(new McpDemo(), tool, () -> {});
    }

    private static Receipt receipt(Channel channel, Tool expected, String digest, Runnable recheck) {
        McpFailure.require(digest != null && digest.matches("[0-9a-f]{64}"));
        var listing = discover(channel, true);
        if (expected == null) McpFailure.require(listing.tools().size() == 1);
        var data = call(channel, listing, McpTools.RECEIPT, expected, Map.of(McpTools.DIGEST, digest), recheck);
        return McpTools.receipt(digest, data);
    }

    private static String report(Channel channel, Tool expected, Runnable recheck) {
        McpFailure.require(expected != null && McpTools.report(expected.name()));
        var data = call(channel, discover(channel, false), expected.name(), expected, Map.of(), recheck);
        return McpTools.summary(expected.name(), data);
    }

    private static JsonNode call(Channel channel, Listing listing, String name, Tool expected,
                                 Map<String, String> args, Runnable recheck) {
        return invoke(channel, listing, name, expected, args, recheck).path("structuredContent");
    }

    private static JsonNode invoke(Channel channel, Listing listing, String name, Tool expected,
                                   Map<String, ?> args, Runnable recheck) {
        McpFailure.require(listing.tools().stream().anyMatch(t -> name.equals(t.name()) && t.allowed()
                && (expected == null || t.fingerprint().equals(expected.fingerprint()))));
        // 握手和目录可能耗时，发送业务参数前再次核对权限、登记版本和资源范围。
        recheck.run();
        var result = request(channel, listing.nextId(), "tools/call", Map.of("name", name, "arguments", args));
        if (expected != null && expected.form() != null && result.path("isError").asBoolean(false)) {
            throw new McpFailure(Reason.REMOTE_ERROR);
        }
        McpFailure.require(result.path("content").isArray() && (!result.has("isError")
                || result.get("isError").isBoolean() && !result.get("isError").booleanValue()));
        return result;
    }

    /** 同一次会话的安全工具目录及下一条 JSON-RPC 编号。 */
    private record Listing(List<Tool> tools, int nextId) {}

    private static Listing discover(Channel channel, boolean hasCallback) {
        return discover(channel, hasCallback, false);
    }

    private static Listing discover(Channel channel, boolean hasCallback, boolean github) {
        var init = request(channel, 1, "initialize", Map.of("protocolVersion", McpTransport.VERSION,
                "capabilities", Map.of(), "clientInfo", Map.of("name", "forge-admin", "version", "1.0")));
        String version = init.path("protocolVersion").stringValue();
        McpFailure.require((McpTransport.VERSION.equals(version) || "2025-06-18".equals(version))
                && init.path("capabilities").path("tools").isObject()
                && init.path("serverInfo").path("name").isString()
                && init.path("serverInfo").path("version").isString());
        channel.negotiated(version);
        channel.post(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        var tools = new ArrayList<Tool>();
        var names = new HashSet<String>();
        var cursors = new HashSet<String>();
        Map<String, Object> params = Map.of();
        // 游标只回传给同一会话。拒绝重复游标、重复工具名和部分目录，防止用歧义声明取得授权。
        for (int id = 2; id <= 9; id++) {
            var result = request(channel, id, "tools/list", params);
            var list = result.path("tools");
            McpFailure.require(list.isArray() && tools.size() + list.size() <= 64);
            for (var entry : list) {
                var tool = McpTools.inspect(entry, hasCallback, github);
                McpFailure.require(names.add(tool.name()));
                tools.add(tool);
            }
            if (!result.hasNonNull("nextCursor")) return new Listing(List.copyOf(tools), id + 1);
            String cursor = result.get("nextCursor").stringValue();
            McpFailure.require(cursor != null && !cursor.isBlank() && cursor.length() <= 512 && cursors.add(cursor));
            params = Map.of("cursor", cursor);
        }
        throw new McpFailure(Reason.INVALID);
    }

    private static JsonNode request(Channel exchange, int id, String method, Map<String, Object> params) {
        var body = exchange.post(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params));
        try {
            var rpc = AgentJson.readCommand(body, JsonNode.class);
            McpFailure.require(rpc != null && "2.0".equals(rpc.path("jsonrpc").stringValue())
                    && rpc.path("id").isIntegralNumber() && Integer.toString(id).equals(rpc.get("id").toString())
                    && rpc.path("result").isObject() && !rpc.has("error") && !rpc.has("method"));
            return rpc.get("result");
        } catch (JacksonException malformed) {
            throw new McpFailure(Reason.INVALID);
        }
    }
}
