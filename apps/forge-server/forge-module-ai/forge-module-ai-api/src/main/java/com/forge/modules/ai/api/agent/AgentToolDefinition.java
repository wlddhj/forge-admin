package com.forge.modules.ai.api.agent;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 由工具所属模块维护的静态描述，供运行时和管理端使用。它不携带执行实例或资源授权。 */
public record AgentToolDefinition(String code, String title, String module, Scope scope, Effect effect,
                                  boolean requiresApproval, String description, Map<String, Object> inputSchema,
                                  @JsonIgnore Class<?> argumentType) {
    /** 保留使用显式参数 Schema 的既有工具定义。 */
    public AgentToolDefinition(String code, String title, String module, Scope scope, Effect effect,
                               boolean requiresApproval, String description, Map<String, Object> inputSchema) {
        this(code, title, module, scope, effect, requiresApproval, description, inputSchema, null);
    }

    /** CONVERSATION 可在通用入口开放，BUSINESS 由业务模块按本次资源授权绑定。 */
    public enum Scope { CONVERSATION, BUSINESS }

    /** 工具对业务数据的副作用。 */
    public enum Effect { READ, WRITE }

    /** 风险来自代码声明，管理端不能降低。高风险工具仍须经过人工审批或业务命令。 */
    public enum Risk {
        /** 常规只读操作。 */
        READ,
        /** 访问受限文档、外部站点或按次授权的业务资源。 */
        RESTRICTED,
        /** 人工审批或写入。 */
        HIGH
    }

    /** 目录、预览和执行审计共同使用的风险分级。 */
    @JsonProperty("risk")
    public Risk risk() {
        if (requiresApproval || effect == Effect.WRITE) return Risk.HIGH;
        return scope == Scope.BUSINESS || "document_search".equals(code) || "http_fetch".equals(code)
                ? Risk.RESTRICTED : Risk.READ;
    }

    public AgentToolDefinition {
        if (code == null || !code.matches("[a-zA-Z0-9_-]{1,64}") || title == null || title.isBlank()
                || module == null || module.isBlank() || description == null || description.isBlank()) {
            throw new IllegalArgumentException("Agent 工具描述无效");
        }
        Objects.requireNonNull(scope);
        Objects.requireNonNull(effect);
        inputSchema = Map.copyOf(inputSchema);
    }

    /** 声明对象参数及必填字段。参数的类型、范围和说明都由同一份 Schema 提供。 */
    public static Map<String, Object> objectSchema(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", Map.copyOf(properties),
                "required", List.of(required), "additionalProperties", false);
    }

    /** 声明可由 {@link ScopedReadTool} 绑定到本次业务资源的无参查询。 */
    public static AgentToolDefinition businessLookup(String code, String title, String module, String description) {
        return new AgentToolDefinition(code, title, module, Scope.BUSINESS, Effect.READ, false, description, objectSchema(Map.of()));
    }

    /** 声明由 {@link AssistantReadTool} 执行的无参只读查询。 */
    public static AgentToolDefinition assistantLookup(String code, String title, String module, String description) {
        return new AgentToolDefinition(code, title, module, Scope.CONVERSATION, Effect.READ, false, description, objectSchema(Map.of()));
    }
}
