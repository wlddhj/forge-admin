package com.forge.modules.workflow.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 校验流程设计的 AI 配置变更，不参与引擎运行或部署既有模型。 */
@Component
@RequiredArgsConstructor
public class WorkflowAiSettings {
    private final ObjectMapper json;
    private final BusinessAiEntryPolicy businessAi;

    private record Settings(JsonNode type, JsonNode approval, JsonNode routing, JsonNode callAi) {}

    /** 新建及直接部署时 previous 为空。关闭后只允许原节点原样保留 AI 设置。 */
    public void check(String previous, String proposed) {
        if (Objects.equals(previous, proposed) || businessAi.enabled()) return;
        if (!snapshot(previous).equals(snapshot(proposed))) {
            throw new BusinessException(503, "业务 AI 入口已关闭，请保留原有 AI 审批和路由节点及配置");
        }
    }

    private Map<String, Settings> snapshot(String model) {
        var result = new HashMap<String, Settings>();
        if (model != null && !model.isBlank()) {
            try {
                collect(json.readTree(model), result);
            } catch (JacksonException invalid) {
                throw new BusinessException(400, "无法核对流程模型，请检查流程 JSON");
            }
        }
        return result;
    }

    // 覆盖根节点、子节点和所有分支容器。按稳定键比较，允许改名和无关的普通节点增删。
    private void collect(JsonNode node, Map<String, Settings> result) {
        if (node.isObject()) {
            var ext = node.path("extendConfig");
            if (ext.hasNonNull("aiApproval") || ext.hasNonNull("aiRouting") || node.hasNonNull("callAi")) {
                String key = node.path("nodeKey").asString("");
                var value = new Settings(node.get("type"), ext.get("aiApproval"), ext.get("aiRouting"), node.get("callAi"));
                if (key.isBlank() || result.putIfAbsent(key, value) != null) {
                    throw new BusinessException(400, "无法核对流程 AI 设置，请检查节点标识");
                }
            }
        }
        if (node.isObject() || node.isArray()) {
            for (var child : node) collect(child, result);
        }
    }
}
