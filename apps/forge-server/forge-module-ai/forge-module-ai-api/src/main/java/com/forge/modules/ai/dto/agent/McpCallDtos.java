package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.dto.agent.McpDtos.Call;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.List;

/** 只读调用诊断。列表、详情与持久化投影分开，禁止直接序列化持久化记录。 */
public final class McpCallDtos {
    private McpCallDtos() {}

    /** 时间沿用管理端本地时间，首尾均包含。工具按本地编码或远端名称精确匹配。 */
    public record Query(@NotNull @Min(1) Integer pageNum, @NotNull @Min(1) @Max(1000) Integer pageSize,
                        @Pattern(regexp = "[A-Z][A-Z0-9_]{0,31}") String serviceCode,
                        @Size(min = 1, max = 128) String tool,
                        @Pattern(regexp = "[A-Z_]{1,24}") String resultCode,
                        @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startTime,
                        @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime,
                        @Positive Long runId) {}

    /** 由图执行器及注册表生成，approved 表示本次决策有人工批准，不能从请求或模型参数反推。 */
    public record Origin(Long runId, String approvalMode, boolean approved) {}

    /** 持久化阶段使用固定枚举，展示文案来自本地协议实现，不包含远端错误或参数。 */
    public enum Phase {
        PREPARE("权限与配额检查"), CONNECT("地址校验与连接准备"), INIT("协议握手"), LIST("工具发现与契约校验"),
        CHECK("调用前权限复核"), VERIFY("调用前仓库核验"), SEND_CHECK("发送前授权确认"),
        CALL("工具查询"), RESULT("响应解析与过滤"),
        RECHECK("返回后权限复核"), REVERIFY("返回后仓库核验"), DELIVER_CHECK("交付前授权确认"), SAVE("保存发现结果");

        public final String title;
        Phase(String title) { this.title = title; }
    }

    /** 同步执行的连续阶段耗时，单位毫秒，允许为 0。 */
    public record Span(Phase phase, int elapsedMs) {}

    /** 终态快照。binding 为本地生成的授权工具编码，仅用于关联同一授权。authenticated 为空表示没有进入仓库核验，retryAt 为本次限流建议的 Unix 秒。 */
    public record Trace(List<Span> spans, boolean attempted, boolean responded, String approvalMode,
                        Boolean approved, Boolean authenticated, Long retryAt, String binding) {}

    /** 只查运行所有者及当前配置名。内部核对归属后才能返回关联信息。 */
    public record RunLink(Long userId, String agentName) {}

    /** 仅供 Mapper 读取，traceJson 不能透传。 */
    public record Stored(String id, String toolCode, String remoteTool, String serviceCode, String resultCode,
                         Integer elapsedMs, LocalDateTime createTime, String timeoutDetail, String botIdentityId,
                         Integer botRevision, String botExecutionId, Long runId, String traceJson) {
        /** 与列表相同的最小审计字段。 */
        public Call summary() {
            return new Call(id, toolCode, remoteTool, serviceCode, resultCode, elapsedMs, createTime, timeoutDetail,
                    botIdentityId, botRevision, botExecutionId);
        }
    }

    /** 阶段名称由服务端生成，耗时单位为毫秒。 */
    public record Step(String title, int elapsedMs) {}

    /** 仅可读的运行有编号。无阶段时外发状态未知，不能当作未发送。 */
    public record Detail(Call call, String runId, String agentName, String toolTitle, String repository,
                         String approvalMode, Boolean approved, Boolean authenticated,
                         Boolean attempted, Boolean responded, List<Step> steps, String advice) {}
}
