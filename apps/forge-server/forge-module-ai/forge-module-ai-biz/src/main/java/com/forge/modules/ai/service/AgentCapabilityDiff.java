package com.forge.modules.ai.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Change;
import com.forge.modules.ai.entity.AiAgentConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/** 只比较可编辑字段。模型按节点比较，提示内容只传长度和指纹，避免在差异响应中复制正文。 */
final class AgentCapabilityDiff {
    private AgentCapabilityDiff() {}

    /** 左侧来自数据库，右侧已经过全局配置保存校验。 */
    static List<Change> between(AiAgentConfig current, AiAgentConfig next, ObjectMapper json) {
        var changes = new ArrayList<Change>();
        add(changes, "Agent 名称", current.getAgentName(), next.getAgentName());
        add(changes, "描述", current.getDescription(), next.getDescription());
        add(changes, "任务指导", stamp(current.getSystemPrompt()), stamp(next.getSystemPrompt()));
        add(changes, "用户提示词模板", stamp(current.getUserPromptTemplate()), stamp(next.getUserPromptTemplate()));
        add(changes, "步数上限", current.getMaxSteps(), next.getMaxSteps());
        add(changes, "每轮工具数", current.getToolsPerStep(), next.getToolsPerStep());
        add(changes, "运行时限（秒）", current.getTimeoutSeconds(), next.getTimeoutSeconds());
        add(changes, "备注", current.getRemark(), next.getRemark());
        var before = bindings(current, json);
        var after = bindings(next, json);
        var keys = new TreeSet<>(before.propertyNames());
        keys.addAll(after.propertyNames());
        for (var key : keys) {
            var a = before.path(key);
            var b = after.path(key);
            if (!a.equals(b)) {
                var left = label(a);
                var right = label(b);
                if (left.equals(right)) {
                    left += " · " + stamp(a.toString());
                    right += " · " + stamp(b.toString());
                }
                add(changes, "模型 · " + key, left, right);
            }
        }
        return List.copyOf(changes);
    }

    private static JsonNode bindings(AiAgentConfig config, ObjectMapper json) {
        try {
            if (config.getModelBindings() != null) {
                var result = json.readTree(config.getModelBindings());
                if (result != null && result.isObject()) return result;
            }
        } catch (RuntimeException ignored) {
            // 损坏的旧配置允许在预览中修复，不能回显原始 JSON。
        }
        return json.createObjectNode();
    }

    private static String label(JsonNode node) {
        if (node.isMissingNode()) return "未指定";
        if (node.has("modelId")) return "指定模型 #" + node.path("modelId").asLong(0);
        return switch (node.path("modelType").asText("")) {
            case "text" -> "默认文本模型";
            case "multimodal" -> "默认多模态模型";
            default -> "无效绑定";
        };
    }

    private static String stamp(String text) {
        if (text == null || text.isEmpty()) return "";
        return text.length() + " 字符 · " + DigestUtil.sha256Hex(text).substring(0, 12);
    }

    private static void add(List<Change> changes, String label, Object left, Object right) {
        var a = Objects.toString(left, "");
        var b = Objects.toString(right, "");
        if (!a.equals(b)) changes.add(new Change(label, a.isEmpty() ? "未设置" : a, b.isEmpty() ? "未设置" : b));
    }
}
