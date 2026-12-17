package com.forge.modules.ai.dto.skill;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.LocalDateTime;

/** 经验复用接口。客户端只能确认指定预览、选择驳回原因或给新技能命名，不能传入来源正文。 */
public final class ExperienceDtos {
    private ExperienceDtos() {}

    private static final String HASH = "[0-9a-f]{64}";
    private static final String REASONS = "DUPLICATE|TOO_SPECIFIC|INSUFFICIENT";

    /** 未提交的预览没有 id、状态和时间。审阅列表只暴露来源编号和本人标记，不返回身份与原始证据。 */
    public record Entry(Long id, Long runId, boolean mine, String title, String description, String instructions,
                        String fingerprint, String state, String reason, Long skillId, String skillCode, String draftHash,
                        LocalDateTime createTime, LocalDateTime updateTime) {}

    /** 本人确认结果已验收，并同意将预览中的方法提交给当前租户审阅。 */
    public record Submit(@NotNull @AssertTrue Boolean accepted, @NotNull @Pattern(regexp = HASH) String fingerprint) {}

    /** 采纳仅新建私有工作稿，初始修订号由服务端指定。 */
    public record Adopt(@NotNull @Pattern(regexp = HASH) String fingerprint,
                        @NotNull @Pattern(regexp = "[a-z][a-z0-9-]{1,47}") String code) {}

    /** 驳回原因只使用受控枚举，避免意见栏被用来转录原文。 */
    public record Reject(@NotNull @Pattern(regexp = HASH) String fingerprint,
                         @NotNull @Pattern(regexp = REASONS) String reason) {
        /** 服务内部调用与 HTTP 入口使用同一组原因码。 */
        public static boolean validReason(String reason) {
            return reason != null && reason.matches(REASONS);
        }
    }
}
