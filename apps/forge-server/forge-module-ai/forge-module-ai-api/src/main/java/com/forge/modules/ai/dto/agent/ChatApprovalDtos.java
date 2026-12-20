package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** 对话内审批协议。编号以十进制字符串返回，展示用版本不能作为授权或运行凭据。 */
public final class ChatApprovalDtos {
    private ChatApprovalDtos() {}

    /** 本人运行最近一次通用工具待办的状态。只含编号和原待办状态，不含办理人、意见或参数。 */
    public record State(String runId, String todoId, String status) {}

    /** 单次调用的本地标题、可选专家、外发标记和经目录核对的参数。仅 MCP 返回本地适配器代号。 */
    public record Call(String title, String expert, boolean external, String adapter, Map<String, String> parameters) {}

    /**
     * 待办确认卡片。仅可办理时返回版本与调用明细。firstApproval 表示批准成功后可能在本会话复用。
     * unavailable 表示不能完整核对本次执行范围，此时不得通过，仍允许有资格的人驳回。
     */
    public record Review(State todo, String version, boolean canApprove, boolean canReject,
                         boolean firstApproval, boolean unavailable, List<Call> calls) {}

    /** 只能决定已展示的整批调用。目标、参数、审批人和执行上下文均取自服务端。 */
    public record Decision(
            @NotNull @Positive Long todoId,
            @NotNull @Pattern(regexp = "[a-f0-9]{64}") String version,
            @NotNull Boolean approved,
            @Size(max = 500) String comment) {}
}
