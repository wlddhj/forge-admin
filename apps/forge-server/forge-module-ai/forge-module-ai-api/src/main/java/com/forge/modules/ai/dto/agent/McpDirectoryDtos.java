package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
    /** 一次 MCP 调用的最长等待时间，覆盖初始化、发现和查询。 */
    public static final int MAX_TIMEOUT_SECONDS = 60;

    private McpDirectoryDtos() {}

    /** 新增时版本为空，编辑时必须匹配。令牌留空只允许沿用同地址的原凭据。超时留空使用服务默认值。 */
    public record Save(@NotNull @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}", message = "服务编码格式错误") String code,
                       @NotBlank @Size(max = 64) String name, @NotBlank @Size(max = 512) String endpoint,
                       @Positive Long callbackId,
                       @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String token, @Positive Integer revision,
                       @Min(1) @Max(MAX_TIMEOUT_SECONDS) Integer timeoutSeconds) {
        /** 兼容使用默认超时的登记请求。 */
        public Save(String code, String name, String endpoint, Long callbackId, String token, Integer revision) {
            this(code, name, endpoint, callbackId, token, revision, null);
        }

        @Override public String toString() { return "MCP 服务登记"; }
    }

    /**
     * 仅接受已测试的只读工具。publicRead 申请免审批资格，仓库编号由服务端核验。
     * authenticatedVerification 仅在授权人明确同意向适配器指定的核验服务复用令牌时为真，省略时匿名。
     */
    public record Grant(@NotNull @Positive Integer revision, @NotNull @Size(max = 64)
                        List<@NotNull @Pattern(regexp = "[a-zA-Z0-9_.-]{1,128}") String> tools,
                        @Size(max = 140) String repository, Boolean publicRead, Boolean authenticatedVerification) {
        /** 兼容 6D+ 的匿名仓库核验。 */
        public Grant(Integer revision, List<String> tools, String repository, Boolean publicRead) {
            this(revision, tools, repository, publicRead, false);
        }

        /** 未明确申请免审批的仓库保留原审批下限。 */
        public Grant(Integer revision, List<String> tools, String repository) { this(revision, tools, repository, false); }

        /** 保留 6B+ 的本地汇总和回执授权。 */
        public Grant(Integer revision, List<String> tools) { this(revision, tools, null); }
    }

    /** 试查只接受已登记服务版本、工具名称和业务参数。调用日志不记录参数和结果。 */
    public record Trial(@NotNull @Positive Integer revision,
                        @NotNull @Pattern(regexp = "[a-zA-Z0-9_.-]{1,128}") String name,
                        @NotNull @Size(max = 24) Map<String, Object> arguments) {
        @Override public String toString() { return "MCP 工具试查"; }
    }

    /** github 仅兼容已有快照和旧管理端。适配器按登记地址选择，不能依赖此标记授权。 */
    public record Form(boolean github, Map<String, Object> schema, String repository, String agentCode) {
        /** 通用查询不能接收旧版专用表单或已绑定仓库的参数快照。 */
        public boolean unscoped() { return !github && repository == null; }

        /** 只更新已授权资源与工具编码，撤权时两项均为空，保留原参数契约。 */
        public Form bind(String resource, String code) { return new Form(github, schema, resource, code); }
    }

    /** 供 Mapper 内部使用的服务快照。catalog 为发现结果，grants 为实际授权名称，均不含远端描述。publicRepositoryId 为空时禁止免审批，authenticatedVerification 仅记录复用许可。 */
    public record Row(long id, String code, String name, String endpoint, Long callbackId, String catalog,
                      String grants, LocalDateTime checkedAt, int revision, Integer timeoutSeconds, Long publicRepositoryId,
                      boolean authenticatedVerification) {}

    /** 经过校验的名称、本地用途、不可授权原因和契约指纹。reason 非空时禁止勾选。 */
    public record Tool(String name, String title, String reason, String fingerprint, Form form) {
        /** 原有固定工具和不可用项均无动态表单。 */
        public Tool(String name, String title, String reason, String fingerprint) {
            this(name, title, reason, fingerprint, null);
        }

        /** 未识别、非只读或参数不匹配的工具仅可查看。 */
        public boolean allowed() { return reason == null; }
    }

    /**
     * 管理端投影。仅登记人员可见登记地址，任何人都不能查看令牌。adapter 为本地适配标识。
     * publicRead 表示免审批资格，authenticatedVerification 表示已授权复用令牌核验。
     * verificationHost 是由本地适配器指定的令牌接收域名，为空时不能申请认证核验。
     */
    public record Item(String id, String code, String name, String endpoint, String callbackId,
                       List<Tool> tools, List<String> grants, LocalDateTime checkedAt, int revision,
                       Integer timeoutSeconds, int effectiveTimeoutSeconds, boolean publicRead, String adapter,
                       boolean authenticatedVerification, String verificationHost) {}

    /** 仅包含当前租户在线登记的服务。onlineAllowed 为 false 时仍可管理登记、撤权和使用演示。 */
    public record Directory(boolean onlineAllowed, List<Item> services) {}

    /** 测试与调用结果。通用工具的外部数据仅返回限长、脱敏的纯文本。 */
    public record Outcome(boolean success, String message) {}
}
