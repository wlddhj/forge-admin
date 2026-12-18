package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/** 固定协议版本、只读工具名与返回结构。远端目录只能否决本次查询，不能扩充本地能力。 */
@Component
@RequiredArgsConstructor
class McpClient {
    private static final String TOOL = "workflow_callback_receipt";
    private static final String ARG = "payloadSha256";
    private final McpTransport transport;

    /** 独立完成握手、目录核验和一次查询。查到的文字、链接、资源和错误信息均不进入业务输出。 */
    Receipt lookup(Server server, String token, String digest, Runnable recheck) {
        McpFailure.require(digest != null && digest.matches("[0-9a-f]{64}"));
        var exchange = transport.new Exchange(URI.create(server.endpoint()), token,
                Duration.ofSeconds(McpTransport.TIMEOUT_SECONDS));
        var init = request(exchange, 1, "initialize", Map.of("protocolVersion", McpTransport.VERSION,
                "capabilities", Map.of(), "clientInfo", Map.of("name", "forge-admin", "version", "1.0")));
        McpFailure.require(McpTransport.VERSION.equals(init.path("protocolVersion").stringValue())
                && init.path("capabilities").path("tools").isObject()
                && init.path("serverInfo").path("name").isString()
                && init.path("serverInfo").path("version").isString());
        exchange.post(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        checkTool(request(exchange, 2, "tools/list", Map.of()));

        // 外部握手可能耗时，发送唯一业务参数前再查一次租户开关、工具授权和投递范围。
        recheck.run();
        var result = request(exchange, 3, "tools/call", Map.of("name", TOOL, "arguments", Map.of(ARG, digest)));
        McpFailure.require(result.path("content").isArray() && (!result.has("isError")
                || result.get("isError").isBoolean() && !result.get("isError").booleanValue()));
        var data = result.path("structuredContent");
        McpFailure.require(data.isObject() && data.size() == 2 && digest.equals(data.path(ARG).stringValue())
                && data.path("status").isString());
        return switch (data.get("status").stringValue()) {
            case "PROCESSED" -> new Receipt(true, "接收方报告已处理。请结合业务系统的实际状态核对。");
            case "PROCESSING" -> new Receipt(true, "接收方报告仍在处理，建议稍后再次查询。");
            case "REJECTED" -> new Receipt(true, "接收方报告已拒绝，请在接收系统核对拒绝原因。");
            case "NOT_FOUND" -> new Receipt(false, "接收方暂未找到匹配回执，无法确认业务处理结果。");
            default -> throw new McpFailure(Reason.INVALID);
        };
    }

    private static JsonNode request(McpTransport.Exchange exchange, int id, String method, Map<String, Object> params) {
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

    /** 首批只接收一个专用工具，禁止翻页扩展、写工具提示或远端要求追加其他参数。 */
    private static void checkTool(JsonNode result) {
        var tools = result.path("tools");
        McpFailure.require(tools.isArray() && tools.size() == 1 && !result.has("nextCursor"));
        var tool = tools.get(0);
        var readOnly = tool.path("annotations").path("readOnlyHint");
        var destructive = tool.path("annotations").get("destructiveHint");
        var schema = tool.path("inputSchema");
        var required = schema.path("required");
        McpFailure.require(TOOL.equals(tool.path("name").stringValue()) && readOnly.isBoolean() && readOnly.booleanValue()
                && (destructive == null || destructive.isBoolean() && !destructive.booleanValue())
                && "object".equals(schema.path("type").stringValue()) && schema.path("properties").size() == 1
                && "string".equals(schema.path("properties").path(ARG).path("type").stringValue())
                && required.isArray() && required.size() == 1 && ARG.equals(required.get(0).stringValue()));
    }
}
