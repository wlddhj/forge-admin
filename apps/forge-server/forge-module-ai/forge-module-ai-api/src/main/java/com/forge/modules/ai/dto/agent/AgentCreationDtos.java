package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 创建向导仅接收可编辑内容。图、编码、工具范围、启用状态及试跑凭证均由服务端生成。 */
public final class AgentCreationDtos {
    private AgentCreationDtos() {}

    /** 固定的内置技能版本。模板不导入任何租户内容。 */
    public record Skill(String ref, String name) {}

    /** 工具仅为启用后的操作建议，permissions 列出对应管理或调用权限，不是授权条目。 */
    public record Suggestion(String name, String setup, List<String> permissions) {}

    /** 平台内置的应用模板与虚构试跑输入。code 是稳定标识，不能作为配置主键使用。 */
    public record Template(String code, String name, String description, String systemPrompt, int maxSteps,
                           String sample, List<Skill> skills, List<Suggestion> tools) {}

    /** modelId 留空跟随默认文本模型。skillBindings 只允许模板列出的版本，空数组表示不使用技能。 */
    public record Draft(@NotBlank @Size(max = 50) String template, @NotBlank @Size(max = 100) String agentName,
                        @NotNull @Size(max = 500) String description, @NotBlank @Size(max = 16000) String systemPrompt,
                        @Positive Long modelId, @Min(1) @Max(50) int maxSteps,
                        @NotNull @Size(max = 3) List<@NotBlank @Size(max = 64) String> skillBindings) {
        /** 不能夹带现有配置编号、租户、凭据、白名单或任意模型 JSON。 */
        @JsonAnySetter
        public void reject(String key, Object value) {
            throw new IllegalArgumentException("存在不支持的向导配置项");
        }
    }

    /** 只使用当前预览对应的草稿与脱敏样例，不执行任何工具。 */
    public record TrialRequest(@Valid @NotNull Draft draft, @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String fingerprint,
                               @NotBlank @Size(max = 1200) String input) {}

    /** receipt 只在试跑成功后返回给当前向导，expiresAt 为有效期截止的 Unix 秒。 */
    public record Tested(AgentCapabilityDtos.Trial result, String receipt, long expiresAt) {}

    /** 模型调用失败时只回传本次用量和固定原因码，不含正文、凭证或上游异常。未返回的 token 计数为空，耗时单位为毫秒。 */
    public record TrialFailure(String fingerprint, String reason, Integer inputTokens, Integer outputTokens,
                               long durationMs, int maxTokens) {}

    /** 确认全局创建时重新解析草稿，禁止用前端传入的试跑结果决定是否放行。 */
    public record Publish(@Valid @NotNull Draft draft, @NotBlank @Size(max = 1024) String receipt) {}

    /** 已启用的配置标识。应用中心仍依据读者的角色和对话权限独立决定可见性。 */
    public record Created(Long id, String agentCode, String agentName) {}
}
