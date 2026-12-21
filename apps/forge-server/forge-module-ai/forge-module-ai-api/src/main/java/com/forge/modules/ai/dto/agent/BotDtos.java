package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.Set;

/** BOT 试点的管理接口。客户端不得指定执行人、租户、工具、模型、调度窗口或预算流水。 */
public final class BotDtos {
    private BotDtos() {}
    public static final String TIME = "([01][0-9]|2[0-3]):[0-5][0-9]";

    /** 后端从已注册的执行器投影，页面据此展示入口。汇报标签仅在支持审批时返回，不作为授权凭据。 */
    public record Capabilities(boolean serviceIdentity, boolean reportable, String permissionLabel, String metricLabel) {}

    /** 仅列出已部署的只读岗位，编码固定到同名业务 Agent。 */
    public record Template(String code, String name, String description, String toolName, int timeoutSeconds,
                           Capabilities capabilities, Set<String> supportedTools) {}

    /** identityId、identityRevision 仅 MCP 岗位必填，必须同时匹配。新增版本为 0，编辑提交读取到的版本。时间为上海时间 HH:mm，静默起止须同时提供或同时省略。 */
    public record Settings(@NotBlank @Size(max = 80) String botName,
                           @NotBlank @Size(max = 50) String templateCode,
                           @NotNull @Pattern(regexp = TIME) String firstTime,
                           @NotNull @Min(1) @Max(24) Integer intervalHours,
                           @Pattern(regexp = TIME) String quietStart, @Pattern(regexp = TIME) String quietEnd,
                           @NotNull @Min(1) @Max(100) Integer dailyLimit, @NotNull @Min(0) Integer revision,
                           @Positive Long identityId, @Positive Integer identityRevision) {}

    /** 调度开关按版本更新，启用后才计算首个周期。 */
    public record Switch(@NotNull @Min(1) Integer revision, @NotNull Boolean enabled) {}

    /** 手动触发和重试均须确认当前版本。 */
    public record Version(@NotNull @Min(1) Integer revision) {}

    /** 本人各岗位当日已用、预留次数合计。 */
    public record Usage(long botId, int occupied) {}

    /** 本人岗位，MCP 服务身份编号与授权版本可空。occupied 为上海当日已消耗与预留之和。 */
    public record Job(long id, String botName, String templateCode, String templateName, String ownerName,
                      String state, String firstTime, int intervalHours, String quietStart, String quietEnd,
                      int dailyLimit, int occupied, LocalDateTime nextFireTime, int revision,
                      Long identityId, Integer identityRevision, Capabilities capabilities) {}

    /** 记录原尝试的可空身份编号及版本。草稿单独鉴权读取。retryable 仅表示该失败尝试还没有后继，提交时重新核对权限和额度。 */
    public record Execution(long id, LocalDateTime windowTime, int attemptNo, String triggerType,
                            String state, int revision, String budgetState, int dailyLimit, Long runId,
                            LocalDateTime createTime, LocalDateTime finishTime, String message, boolean retryable,
                            Long identityId, Integer identityRevision) {}
}
