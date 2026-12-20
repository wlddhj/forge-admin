package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Risk;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 独立 Agent 能力预览协议。租户、用户、执行模式、权限与工具均由服务端决定。 */
public final class AgentCapabilityDtos {
    private AgentCapabilityDtos() {}

    /** 与全局编辑表单共用的可变字段。空值沿用当前配置，时间单位为秒。 */
    public record Draft(@Size(max = 100) String agentName, @Size(max = 500) String description,
                        @Size(max = 16000) String systemPrompt, @Size(max = 16000) String userPromptTemplate,
                        @Size(max = 8192) String modelBindings, @Min(1) @Max(50) Integer maxSteps,
                        @Min(1) Integer toolsPerStep, @Min(1) Integer timeoutSeconds,
                        @Size(max = 255) String remark) {
        /** 禁止客户端夹带来源、工具、角色、技能引用等非编辑项。 */
        @JsonAnySetter
        public void reject(String key, Object value) {
            throw new IllegalArgumentException("存在不支持的配置项");
        }
    }

    /** 必须携带最近一次预览指纹。草稿选填，阶段必须来自当前业务定义，输入仅接受脱敏文本。 */
    public record TrialRequest(@Valid Draft draft, @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String fingerprint,
                               @Size(max = 32) String phase, @NotBlank @Size(max = 1200) String input) {}

    /** 只展示节点路由与输出上限，不返回模型密钥、服务地址或请求头。modelId 为空表示节点没有可用模型。 */
    public record Node(String node, String binding, Long modelId, String modelName, String modelType,
                       Integer maxTokens, boolean fastResponse) {}

    /** 轮数、每轮工具个数、运行时限（秒）。空值表示未施加该项独立限制。 */
    public record Budget(Integer maxSteps, Integer toolsPerStep, Integer timeoutSeconds) {}

    /** 创建向导单次试跑的实际限制。时限单位为秒，低推理强度仅对本次模型请求生效。 */
    public record TrialLimits(int timeoutSeconds, int maxTokens, boolean lowReasoning) {}

    /** name 为业务定义提供的展示名，试跑只提交 code。时限（秒）和单次输出上限已取各层限制的交集。 */
    public record Phase(String code, String name, int timeoutSeconds, Integer maxTokens, String protocol) {}

    /** approvalMode 为当前租户对话工具的审批方式，业务入口为空。风险保留原静态声明。 */
    public record Tool(String code, String title, boolean requiresApproval, Risk risk, String approvalMode) {
        /** 业务工具按业务授权执行，写入审批独立于通用工具策略。 */
        public Tool(String code, String title, boolean requiresApproval, Risk risk) {
            this(code, title, requiresApproval, risk, null);
        }
    }

    /** 已校验的固定引用和运行内容指纹，不含正文。 */
    public record Skill(String ref, String sha256) {}

    /** 提示词和模板的变更仅返回长度与摘要。 */
    public record Change(String field, String before, String after) {}

    /**
     * 当前用户、租户与入口的只读投影。revision 用于防止保存时覆盖他人的修改。
     * globalOnly 表示平台未选具体租户，仅可核对全局默认值。
     * documentCount 为当前入口可读的绑定文档数，试跑不取原文。
     * fingerprint 用于试跑前重新确认有效配置。issues 非空禁止试跑，仍可查看原因和修复配置。
     */
    public record View(String revision, String fingerprint, String agentName, boolean enabled, boolean business,
                       boolean approvalRequired, boolean globalOnly, boolean scheduled, List<String> sources,
                       String resourceType, List<Node> models,
                       Budget budget, Budget ceiling, List<Phase> phases, List<Tool> tools, int documentCount,
                       boolean inherited, boolean skillsVisible, int skillCount, List<Skill> skills,
                       List<Change> changes, List<String> issues, TrialLimits trialLimits) {}

    /** 单次无工具模型响应。时延单位毫秒，用量未返回时为空，结果仅在当前页面展示。 */
    public record Trial(String fingerprint, String output, boolean truncated, Integer inputTokens,
                        Integer outputTokens, long durationMs, int timeoutSeconds, int maxTokens) {}
}
