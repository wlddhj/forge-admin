package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;

/** 单次巡检的结构化样本。只接受授权列表的首条编号与简短标题，不提取正文、账号、链接等独立字段或保存原始响应。 */
public record GitHubSnapshot(String repository, List<Item> items) {
    /** reference 为空表示该列表明确返回空数组，和未授权、查询失败严格区分。 */
    public record Item(String tool, String reference, String title) {}

    public GitHubSnapshot {
        items = List.copyOf(items);
    }

    /** 兼容 GitHub 列表数组和带分页信息的外壳。未知结构、多条结果、截断文本均拒绝，不能按空列表汇报。 */
    static Item read(String tool, String result) {
        try {
            JsonNode root = AgentJson.readCommand(result, JsonNode.class);
            McpFailure.require(root != null);
            var data = root.has("data") ? root.path("data") : root;
            var keys = switch (tool) {
                case "list_issues" -> List.of("issues", "items", "nodes");
                case "list_pull_requests" -> List.of("pull_requests", "pullRequests", "items", "nodes");
                case "list_commits" -> List.of("commits", "items", "nodes");
                default -> throw new McpFailure(McpFailure.Reason.INVALID);
            };
            if (data.isObject()) {
                var present = keys.stream().filter(data::has).toList();
                McpFailure.require(present.size() == 1);
                data = data.path(present.getFirst());
                if (data.isObject()) data = data.path("nodes");
            }
            McpFailure.require(data.isArray() && data.size() <= 1);
            if (data.isEmpty()) return new Item(tool, null, "");
            var row = data.get(0);
            if ("list_commits".equals(tool)) {
                var sha = row.path("sha").asString("");
                McpFailure.require(sha.matches("[A-Fa-f0-9]{40}"));
                return new Item(tool, sha.toLowerCase(Locale.ROOT), title(row.path("commit").path("message")));
            }
            var number = row.path("number");
            McpFailure.require(number.isIntegralNumber() && number.canConvertToLong() && number.asLong() > 0);
            return new Item(tool, "#" + number.asLong(), title(row.path("title")));
        } catch (JacksonException invalid) {
            throw new McpFailure(McpFailure.Reason.INVALID);
        }
    }

    // 仅供本人的纯文本结果展示。所有外部字符串均不参与模型指令、模板参数或运行历史摘要。
    private static String title(JsonNode field) {
        if (!field.isString()) return "";
        var text = field.stringValue().lines().findFirst().orElse("").strip();
        return text.codePointCount(0, text.length()) <= 100 ? text : text.substring(0, text.offsetByCodePoints(0, 100)) + "…";
    }
}
