package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/** 记忆管理请求和只读投影。操作人、可见范围和租户由服务端确定。 */
public final class MemoryDtos {
    private MemoryDtos() {}

    /** 首次使用时 enabled=false、revision=0。不修改其他租户的选择。 */
    public record Setting(boolean enabled, int revision) {}

    /** 修改召回开关，携带读到的版本以防旧页面覆盖退出决定。 */
    public record Toggle(@NotNull Boolean enabled, @NotNull @Min(0) Integer revision) {}

    /** 仅在后端读取普通对话本轮正文，不含思考过程或历史上下文，不能作为偏好建议返回。 */
    public record ChatTurn(String question, String answer) {}

    /** 根据一次成功问答生成的待核对偏好。无合适建议时两个字段均为空，不能据此授予保存同意。 */
    public record Suggestion(String content, String keyword) {}

    /** 新建版本为 0。有效天数从本次确认算起，新建个人偏好时可选择关联运行编号或普通回复主键，两者互斥。 */
    public record Save(@NotBlank @Size(max = 200) String content,
                       @Size(max = 40) String keyword,
                       @NotNull @Min(1) @Max(365) Integer validDays,
                       @Positive Long sourceRunId,
                       @Positive Long sourceReplyId,
                       @NotNull @Min(0) Integer revision,
                       @NotNull @AssertTrue(message = "请确认记忆内容与可见范围") Boolean confirmed) {}

    /** 管理页保留过期条目供本人纠错或删除，过期标志以服务端时间为准。 */
    public record Entry(Long id, String scopeType, String keyword, String content, Long sourceRunId,
                        Long sourceReplyId, LocalDateTime expireTime, boolean expired, Integer revision, LocalDateTime updateTime) {}

    /** 仅限本人查询。runId 和 replyId 分别记录来源或采用条目的运行和普通对话回复，开关事件无条目。 */
    public record Activity(Long id, String actionType, Long memoryId, String scopeType, Integer revision,
                           Long runId, Long replyId, LocalDateTime createTime) {}
}
