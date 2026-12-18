package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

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
                        List<@NotNull @Pattern(regexp = "[a-zA-Z0-9_.-]{1,128}") String> tools) {}

    /** 供 Mapper 内部使用的服务快照。catalog 为发现结果，grants 为实际授权名称，均不含远端描述。 */
    public record Row(long id, String code, String name, String endpoint, Long callbackId, String catalog,
                      String grants, LocalDateTime checkedAt, int revision) {}

    /** 经过校验的名称、本地用途、不可授权原因和契约指纹。reason 非空时禁止勾选。 */
    public record Tool(String name, String title, String reason, String fingerprint) {
        /** 未识别、非只读或参数不匹配的工具仅可查看。 */
        public boolean allowed() { return reason == null; }
    }

    /** 管理端投影。仅登记人员可见地址，任何人都不能查看令牌。checkedAt 为空表示需要测试。 */
    public record Item(String id, String code, String name, String endpoint, String callbackId,
                       List<Tool> tools, List<String> grants, LocalDateTime checkedAt, int revision) {}

    /** 仅包含当前租户在线登记的服务。onlineAllowed 为 false 时仍可管理登记、撤权和使用演示。 */
    public record Directory(boolean onlineAllowed, List<Item> services) {}

    /** 连接测试和手动试查的本地说明。业务数据只返回已通过固定结构校验的汇总值。 */
    public record Outcome(boolean success, String message) {}
}
