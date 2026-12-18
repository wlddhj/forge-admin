package com.forge.modules.ai.agent.mcp;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** 本地审核过的只读约定。远端工具名、只读标记和描述均不能单独授予执行能力。 */
final class McpTools {
    static final String RECEIPT = "workflow_callback_receipt";
    static final String ORDERS = "order_backlog_summary";
    static final String INVENTORY = "inventory_alert_summary";
    static final String DIGEST = "payloadSha256";
    // 远端 JSON 对象的键序不能影响已授权契约。数组顺序、字段类型和实际值仍参与比较。
    private static final JsonMapper CANONICAL = JsonMapper.builder().enable(JsonNodeFeature.WRITE_PROPERTIES_SORTED).build();
    private static final Map<String, String> TITLES = Map.of(
            RECEIPT, "流程回调处理回执", ORDERS, "订单积压", INVENTORY, "库存预警");

    private static final Map<String, String> GITHUB = Map.of(
            "list_issues", "Issue 列表", "issue_read", "Issue 详情",
            "list_pull_requests", "拉取请求列表", "pull_request_read", "拉取请求详情", "list_commits", "提交记录");

    private McpTools() {}

    /** GitHub 的仓库注入、响应额度与结果投影只适用于官方域名，拒绝相似域名。 */
    static boolean github(URI uri) {
        return "https".equals(uri.getScheme()) && "api.githubcopilot.com".equalsIgnoreCase(uri.getHost());
    }

    /** 平台审批下限只对官方地址和本地已适配的只读契约开放。通用服务不能凭同名、声明或仓库参数降低审批。 */
    static boolean githubRead(String endpoint, Tool tool) {
        return tool != null && tool.allowed() && tool.form() != null && tool.form().github()
                && GITHUB.containsKey(tool.name()) && McpEndpoint.valid(endpoint) && github(URI.create(endpoint));
    }

    static boolean report(String name) {
        return ORDERS.equals(name) || INVENTORY.equals(name);
    }

    /** 快照仅保留安全名称、固定文案与约定指纹。描述、远端输入样例和错误原文不持久化。 */
    static Tool inspect(JsonNode definition, boolean hasCallback) {
        return inspect(definition, hasCallback, false);
    }

    /** 只读提示只是必要条件。官方工具按本地清单接入，其他服务还须匹配查询命名、参数和人员授权。 */
    static Tool inspect(JsonNode definition, boolean hasCallback, boolean github) {
        var name = definition.path("name").stringValue();
        McpFailure.require(name != null && name.matches("[a-zA-Z0-9_.-]{1,128}"));
        var title = github ? GITHUB.getOrDefault(name, "其他 GitHub 工具") : TITLES.getOrDefault(name, "其他工具");
        Form form = null;
        var annotations = definition.path("annotations");
        var readOnly = annotations.path("readOnlyHint");
        var destructive = annotations.get("destructiveHint");
        var schema = definition.path("inputSchema");
        String reason = null;
        if (!readOnly.isBoolean() || !readOnly.booleanValue()
                || destructive != null && (!destructive.isBoolean() || destructive.booleanValue())) {
            reason = "未明确声明只读或存在写入风险";
        } else if (github && !GITHUB.containsKey(name)) {
            reason = "暂未适配此 GitHub 工具，请选择仓库范围内的查询";
        } else if (github || !TITLES.containsKey(name)) {
            if (!github && (!name.matches("(get|list|read|search|query|lookup|find)_[a-z0-9_]{1,42}")
                    || name.matches(".*_(delete|write|create|update|execute|run|remove|send|push|token|secret|password)(_|$).*")
                    || GITHUB.containsKey(name))) {
                reason = "不在支持的只读查询范围";
            } else {
                try {
                    form = new Form(github, McpArguments.compile(schema, github), null, null);
                    if (!github) title = name;
                } catch (IllegalArgumentException invalid) {
                    reason = "参数结构暂不支持，请使用基础类型的平面参数";
                }
            }
        } else if (!matches(name, schema)) {
            reason = "入参不符合本地约定";
        } else if (RECEIPT.equals(name) && !hasCallback) {
            reason = "请先登记回调编号";
        }
        String hash = DigestUtil.sha256Hex(CANONICAL.writeValueAsBytes(
                List.of(name, schema, definition.path("outputSchema"), annotations)));
        return new Tool(name, title, reason, hash, form);
    }

    private static boolean matches(String name, JsonNode schema) {
        if (!"object".equals(schema.path("type").stringValue())) return false;
        var properties = schema.path("properties");
        var required = schema.path("required");
        if (RECEIPT.equals(name)) {
            return properties.isObject() && properties.size() == 1
                    && "string".equals(properties.path(DIGEST).path("type").stringValue())
                    && required.isArray() && required.size() == 1 && DIGEST.equals(required.get(0).stringValue());
        }
        return (properties.isMissingNode() || properties.isObject() && properties.isEmpty())
                && (required.isMissingNode() || required.isArray() && required.isEmpty());
    }

    /** 汇总工具没有可传入的业务标识，服务端必须按令牌隔离租户。仅接受两项非负整数。 */
    static String summary(String name, JsonNode data) {
        McpFailure.require(data.isObject() && data.size() == 2);
        return switch (name) {
            case ORDERS -> {
                int pending = count(data, "pending");
                int overdue = count(data, "overdue");
                McpFailure.require(overdue <= pending);
                yield "待处理订单 " + pending + " 笔，其中超期 " + overdue + " 笔。";
            }
            case INVENTORY -> "低库存商品 " + count(data, "lowStock") + " 种，缺货商品 " + count(data, "outOfStock") + " 种。";
            default -> throw new McpFailure(McpFailure.Reason.DENIED);
        };
    }

    private static int count(JsonNode data, String field) {
        var value = data.path(field);
        McpFailure.require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0);
        return value.intValue();
    }

    /** 回执不得改变本地投递结论，且必须准确回显本次授权的指纹。 */
    static Receipt receipt(String digest, JsonNode data) {
        McpFailure.require(data.isObject() && data.size() == 2 && digest.equals(data.path(DIGEST).stringValue())
                && data.path("status").isString());
        return switch (data.get("status").stringValue()) {
            case "PROCESSED" -> new Receipt(true, "接收方报告已处理。请结合业务系统的实际状态核对。");
            case "PROCESSING" -> new Receipt(true, "接收方报告仍在处理，建议稍后再次查询。");
            case "REJECTED" -> new Receipt(true, "接收方报告已拒绝，请在接收系统核对拒绝原因。");
            case "NOT_FOUND" -> new Receipt(false, "接收方暂未找到匹配回执，无法确认业务处理结果。");
            default -> throw new McpFailure(McpFailure.Reason.INVALID);
        };
    }
}
