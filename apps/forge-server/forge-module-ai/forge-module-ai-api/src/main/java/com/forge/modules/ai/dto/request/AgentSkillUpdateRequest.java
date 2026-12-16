package com.forge.modules.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 全量替换单 Agent 技能。expected 为打开时的有序引用，bindings 为空数组表示全部解绑。
 * 客户端只能提供版本引用，正文和摘要由服务端目录决定。
 */
public record AgentSkillUpdateRequest(
        @NotNull @Size(max = LIMIT) List<@NotBlank @Size(max = 64) String> expected,
        @NotNull @Size(max = LIMIT) List<@NotBlank @Size(max = 64) String> bindings) {

    /** 限制叠加到每轮模型输入的方法数量。 */
    public static final int LIMIT = 3;
}
