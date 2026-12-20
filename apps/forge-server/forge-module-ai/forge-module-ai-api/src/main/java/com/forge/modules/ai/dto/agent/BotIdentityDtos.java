package com.forge.modules.ai.dto.agent;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** 租户的非登录 BOT 身份。请求不接收执行人、仓库、端点、凭据或远端业务参数。 */
public final class BotIdentityDtos {
    private BotIdentityDtos() {}

    /** 由租户服务授权生成的工具编码及本次看到的服务版本。换仓、改配或重新授权后须重新选择。 */
    public record Binding(@NotBlank @Pattern(regexp = "mcp_[a-z_]{1,38}_[a-f0-9]{20}") String code,
                          @NotNull @Positive Integer serviceRevision) {}

    /** 仅展示本地适配器支持的公开仓库列表查询。核验方式来自原服务授权。 */
    public record Option(Binding binding, String serviceCode, String serviceName, String toolName,
                         String title, String repository, boolean authenticatedVerification) {}

    /** 新建版本为零，更新带最新版本。每日上限按上海自然日计次，最多一项同名工具。 */
    public record Save(@NotNull @Min(0) Integer revision, @NotBlank @Size(max = 80) String name,
                       @NotNull Boolean enabled, @NotNull @Min(1) @Max(100) Integer dailyLimit,
                       @NotNull @Size(max = 3) List<@Valid @NotNull Binding> bindings) {}

    /** 本次只读验证只允许已保存的一个授权。requestId 对应一次确认，重复提交不得再次出站。 */
    public record Trial(@NotNull @Positive Integer revision, @NotNull @Valid Binding binding,
                        @NotNull UUID requestId) {}

    /** 停用不依赖原服务或凭据仍然有效。 */
    public record Disable(@NotNull @Positive Integer revision) {}

    /** 内部数据库投影。bindingsJson 只包含 Binding 数组，不能直接作为页面数据使用。 */
    public record Stored(long id, String name, boolean enabled, int dailyLimit, String bindingsJson, int revision) {}

    /** 当天所有已准入的调用均计入已用次数，包含尚未结束或失败的调用。 */
    public record Usage(long identityId, int used) {}

    /** id 为十进制字符串。已失效的授权仅显示数量，不用同名服务替代。 */
    public record Identity(String id, String name, boolean enabled, int revision, int dailyLimit, int used,
                           List<Binding> bindings, int invalidCount) {}

    /** 分页身份与当前可选授权同源。day 表示本次统计的上海日期，online 为部署开关。 */
    public record Directory(List<Identity> list, long total, LocalDate day, boolean online, List<Option> options) {}
}
