package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.dto.team.TeamToolMode;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** 保存、回显和运行共用的团队工具策略。无效的持久化策略需要管理员修复。 */
public record TeamToolPolicy(TeamToolMode mode, List<String> codes) {

    private static final String INVALID = "团队工具策略无效，请重新设置工具范围";

    public TeamToolPolicy {
        if (mode == null || codes == null || (mode == TeamToolMode.SELECTED ? codes.isEmpty() : !codes.isEmpty())
                || codes.stream().anyMatch(code -> code == null || code.isBlank())
                || new HashSet<>(codes).size() != codes.size()) {
            throw new BusinessException(INVALID);
        }
        codes = List.copyOf(codes);
    }

    /** 旧客户端省略模式时按旧的数组语义解释。显式模式的字段组合必须合法。 */
    public static TeamToolPolicy fromRequest(TeamToolMode mode, List<String> codes) {
        List<String> selected = codes == null ? List.of() : codes;
        return new TeamToolPolicy(mode == null
                ? (selected.isEmpty() ? TeamToolMode.INHERIT : TeamToolMode.SELECTED) : mode, selected);
    }

    /** 历史 NULL、空白和空数组表示继承，非空数组表示指定范围。禁用用独立的 JSON 对象表示。 */
    public static TeamToolPolicy read(String stored) {
        if (stored == null || stored.isBlank()) {
            return fromRequest(null, List.of());
        }
        try {
            JsonNode node = AgentJson.readCommand(stored, JsonNode.class);
            if (node.isObject() && node.size() == 1 && "NONE".equals(node.path("mode").asText())) {
                return new TeamToolPolicy(TeamToolMode.NONE, List.of());
            }
            if (node.isArray() && node.valueStream().allMatch(JsonNode::isString)) {
                return fromRequest(null, node.valueStream().map(JsonNode::asText).toList());
            }
        } catch (RuntimeException invalid) {
            throw new BusinessException(INVALID);
        }
        throw new BusinessException(INVALID);
    }

    /** 复用现有 JSON 列，继承仍写入 SQL NULL，供现有数据及旧调用方继续使用。 */
    public String write() {
        return switch (mode) {
            case INHERIT -> null;
            case NONE -> AgentJson.write(Map.of("mode", TeamToolMode.NONE.name()));
            case SELECTED -> AgentJson.write(codes);
        };
    }

    /** null 继承当前运行目录，空集合显式禁用。 */
    public List<String> filter() {
        return mode == TeamToolMode.INHERIT ? null : codes;
    }
}
