package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;

import java.util.List;
import java.util.Map;

/** 进程内模拟接收方。只有固定样本，不接收用户地址、凭据、业务编号或自由参数。 */
final class McpDemo implements McpTransport.Channel {
    @Override
    public String post(Map<String, Object> message) {
        if ("notifications/initialized".equals(message.get("method"))) return "";
        var params = (Map<?, ?>) message.get("params");
        Object result = switch (message.get("method").toString()) {
            case "initialize" -> Map.of("protocolVersion", McpTransport.VERSION, "capabilities", Map.of("tools", Map.of()),
                    "serverInfo", Map.of("name", "forge-demo", "version", "1"));
            case "tools/list" -> params.containsKey("cursor")
                    ? Map.of("tools", List.of(tool(McpTools.INVENTORY, true), tool("update_order", false)))
                    : Map.of("tools", List.of(tool(McpTools.RECEIPT, true), tool(McpTools.ORDERS, true)), "nextCursor", "2");
            case "tools/call" -> Map.of("content", List.of(), "structuredContent", switch (params.get("name").toString()) {
                case McpTools.ORDERS -> Map.of("pending", 28, "overdue", 3);
                case McpTools.INVENTORY -> Map.of("lowStock", 12, "outOfStock", 2);
                case McpTools.RECEIPT -> Map.of("payloadSha256", "0".repeat(64), "status", "PROCESSED");
                default -> throw new McpFailure(McpFailure.Reason.DENIED);
            });
            default -> throw new McpFailure(McpFailure.Reason.INVALID);
        };
        return AgentJson.write(Map.of("jsonrpc", "2.0", "id", message.get("id"), "result", result));
    }

    private static Object tool(String name, boolean readOnly) {
        var schema = McpTools.RECEIPT.equals(name)
                ? Map.of("type", "object", "properties", Map.of(McpTools.DIGEST, Map.of("type", "string")),
                "required", List.of(McpTools.DIGEST))
                : Map.of("type", "object", "properties", Map.of());
        return Map.of("name", name, "inputSchema", schema, "annotations", Map.of("readOnlyHint", readOnly));
    }
}
