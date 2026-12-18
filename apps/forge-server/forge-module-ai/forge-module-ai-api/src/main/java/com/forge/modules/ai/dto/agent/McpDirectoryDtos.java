package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 在线 MCP 服务只接收本租户的登记字段。凭据只有写入口，发现数据只有服务端能产生。 */
public final class McpDirectoryDtos {
    private McpDirectoryDtos() {}

    /** 新增时版本为空，编辑时必须匹配。令牌留空只允许沿用同地址的原凭据。 */
    public record Save(@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}", message = "服务编码格式错误") String code,
                       @NotBlank @Size(max = 64) String name, @NotBlank @Size(max = 512) String endpoint,
                       @Positive Long callbackId,
                       @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String token, @Positive Integer revision) {
        @Override public String toString() { return "MCP 服务登记"; }
    }

    /** 授权只接收当前已测试版本中明确支持的工具名。空列表撤销全部授权。 */
    public record Grant(@NotNull @Positive Integer revision, @NotNull @Size(max = 64)
                        List<@NotNull @Pattern(regexp = "[a-zA-Z0-9_.-]{1,128}") String> tools,
                        @Size(max = 140) String repository) {
        /** 保留 6B+ 的本地汇总和回执授权。 */
        public Grant(Integer revision, List<String> tools) { this(revision, tools, null); }
    }

    /** 试查只接受已登记服务版本、工具名称和业务参数。调用日志不记录参数和结果。 */
    public record Trial(@NotNull @Positive Integer revision,
                        @NotNull @Pattern(regexp = "[a-zA-Z0-9_.-]{1,128}") String name,
                        @NotNull @Size(max = 24) Map<String, Object> arguments) {
        @Override public String toString() { return "MCP 工具试查"; }
    }

    /** 只保留支持的参数结构。仓库及 Agent 工具编码由服务端在明确授权后绑定，撤权即清空。 */
    public record Form(boolean github, Map<String, Object> schema, String repository, String agentCode) {}

    /** 供 Mapper 内部使用的服务快照。catalog 为发现结果，grants 为实际授权名称，均不含远端描述。 */
    public record Row(long id, String code, String name, String endpoint, Long callbackId, String catalog,
                      String grants, LocalDateTime checkedAt, int revision) {}

    /** 经过校验的名称、本地用途、不可授权原因和契约指纹。reason 非空时禁止勾选。 */
    public record Tool(String name, String title, String reason, String fingerprint, Form form) {
        /** 原有固定工具和不可用项均无动态表单。 */
        public Tool(String name, String title, String reason, String fingerprint) {
            this(name, title, reason, fingerprint, null);
        }

        /** 未识别、非只读或参数不匹配的工具仅可查看。 */
        public boolean allowed() { return reason == null; }
    }

    /** 管理端投影。仅登记人员可见地址，任何人都不能查看令牌。checkedAt 为空表示需要测试。 */
    public record Item(String id, String code, String name, String endpoint, String callbackId,
                       List<Tool> tools, List<String> grants, LocalDateTime checkedAt, int revision) {}

    /** 仅包含当前租户在线登记的服务。onlineAllowed 为 false 时仍可管理登记、撤权和使用演示。 */
    public record Directory(boolean onlineAllowed, List<Item> services) {}

    /** 测试与调用结果。通用工具的外部数据仅返回限长、脱敏的纯文本。 */
    public record Outcome(boolean success, String message) {}
}
