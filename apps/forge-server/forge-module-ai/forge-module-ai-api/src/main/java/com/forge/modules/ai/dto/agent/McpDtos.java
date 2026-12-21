package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.LocalDateTime;
import java.util.List;

/** MCP 试点的租户设置和最小化审计。服务地址、令牌和查询指纹均不返回客户端。 */
public final class McpDtos {
    private McpDtos() {}

    /** 内部投影。bindingHash 用于检测服务端登记变化，不包含令牌。 */
    public record Setting(String serviceCode, String bindingHash, int revision) {}

    /** 只允许选择后端登记的服务，传空值停用，首次保存版本为零。在线服务须再核对服务主键及其版本。 */
    public record Change(@Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String serviceCode,
                         @NotNull @Min(0) Integer revision, String serviceId, Integer serviceRevision) {
        /** 保留仅有运维预置服务的旧调用。 */
        public Change(String serviceCode, Integer revision) { this(serviceCode, revision, null, null); }
    }

    /** 本租户可选的只读服务。凭据只显示是否就绪。 */
    public record Option(String code, String name, String callbackId, boolean credentialReady,
                         String serviceId, Integer serviceRevision) {}

    /** 单次查询审计，id 为十进制字符串。botIdentityId 和 botRevision 仅 BOT 调用有值。botExecutionId 仅巡检尝试有值。超时详情只使用本地阶段与时限。不存业务参数、第三方文本或模型输入。 */
    public record Call(String id, String toolCode, String remoteTool, String serviceCode, String resultCode, Integer elapsedMs,
                       LocalDateTime createTime, String timeoutDetail, String botIdentityId, Integer botRevision, String botExecutionId) {}

    /** 区分部署开关、租户登记与实际可用性。timeoutSeconds 是当前回执服务的整轮时限。 */
    public record Profile(boolean enabled, String serviceCode, int revision, boolean active, boolean agentAllowed,
                          List<Option> options, List<Call> calls, int perMinute, int timeoutSeconds, int maxBytes) {}

    /** 仅供人工对照的本地文案，缺少证据时 available 为 false。 */
    public record Receipt(boolean available, String message) {}
}
