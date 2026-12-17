package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

/** 业务模块注册为 Spring Bean。I 可以携带进程内授权查询，只有准备好的 prompt 会发给模型。 */
public interface AgentDefinition<I, R> {
    /** 稳定编码、业务边界与首次安装的默认配置。管理员配置只能在代码声明的范围内生效。 */
    Spec spec();

    /** 业务模块按当前身份声明入口。默认不公开，声明只读元数据，不加载业务对象或执行 Agent。 */
    default Application application() { return null; }

    /** 声明可用模拟材料评测的业务场景。默认不参与，禁止在此读取租户数据或触发真实调用。 */
    default EvaluationScenario evaluationScenario() { return null; }

    /** 目录专用文案和必须同时具备的菜单、操作权限。导航使用定义编码，不接受可配置 URL。 */
    record Application(String name, String description, Set<String> permissions) {
        public Application {
            permissions = Set.copyOf(permissions);
            if (permissions.isEmpty()) throw new IllegalArgumentException("应用必须声明访问权限");
        }
    }

    /** 最终答案的 JSON 类型。record 构造器可校验必填字段、长度和枚举等领域约束。 */
    Class<R> resultType();

    /** 随代码发布的业务约束。管理员的任务提示词可独立调整。 */
    default String requiredInstructions() { return ""; }

    /** 管理端可预览的静态阶段。复用 prepare 选择的预算，不装载业务对象或动态提示。未声明时只展示定义上限。 */
    default List<Phase> phases() { return List.of(); }

    /** 简单生成任务可优先响应速度。适配的模型在本次运行中降低推理开销，默认沿用模型配置。 */
    default boolean preferFastResponse() { return false; }

    /** 可选的外层任务约束，只在本次运行中保留，普通业务无需提供。 */
    default RunGuard guard(I input) { return null; }

    /** started 在运行入库后关联任务，beforeModel 在每轮及格式重试前重新鉴权，抛错即终止。 */
    record RunGuard(LongConsumer started, Runnable beforeModel) {
        public RunGuard {
            Objects.requireNonNull(started);
            Objects.requireNonNull(beforeModel);
        }
    }

    /** 从业务输入构造模型可见文本和本次授权的只读工具。 */
    Input prepare(I input, ToolExecutionContext scope);

    /**
     * 在记录成功或生成审批提议前，按业务输入和本次成功取得的工具证据验证结论。
     * 在原请求线程运行，应只读且不外呼。纯生成任务可沿用结果 DTO 的结构校验。
     */
    default Completion verifyResult(I input, R result, List<ToolObservation> observations) {
        return Completion.accept(null);
    }

    /** 业务验收结论。summary 由业务代码提供，可进入运行历史，缺省时不记录摘要。 */
    record Completion(boolean accepted, String summary) {
        /** 接受已验证结果，可附不含敏感数据的简短结论。 */
        public static Completion accept(String summary) { return new Completion(true, summary); }

        /** 结论缺少依据或不满足业务条件，工具证据仍返回给调用方。 */
        public static Completion reject() { return reject(null); }

        /** 拒绝结论，可提供进入运行历史的固定说明，禁止包含模型输出或业务数据。 */
        public static Completion reject(String summary) { return new Completion(false, summary); }
    }

    /** 一个定义只归属一种资源和调用来源。预算同时作为管理员可调整的上限。 */
    record Spec(String code, String name, String source, String resourceType, String prompt,
                List<AgentToolDefinition> tools, int maxSteps, int toolsPerStep, int timeoutSeconds) {
        public Spec {
            tools = List.copyOf(tools);
            if (code == null || !code.matches("[a-zA-Z0-9_.-]{1,50}") || name == null || name.isBlank()
                    || name.length() > 100 || source == null || source.isBlank() || source.length() > 80
                    || resourceType == null || resourceType.isBlank() || resourceType.length() > 80
                    || tools.stream().anyMatch(tool -> tool.scope() != AgentToolDefinition.Scope.BUSINESS
                            || tool.effect() != Effect.READ || tool.requiresApproval())
                    || tools.stream().map(AgentToolDefinition::code).distinct().count() != tools.size()
                    || prompt == null || prompt.isBlank() || maxSteps < 1 || maxSteps > 50
                    || toolsPerStep < 1 || timeoutSeconds < 1) {
                throw new IllegalArgumentException("业务 Agent 定义无效");
            }
        }

        /** 存储和日志使用工具编码，描述与参数来自模块声明。 */
        public Set<String> toolCodes() {
            return tools.stream().map(AgentToolDefinition::code).collect(Collectors.toUnmodifiableSet());
        }

        /** 用服务端身份和已授权的业务资源构造调用范围，来源和资源类型直接取自定义。 */
        public ToolExecutionContext scope(Long userId, Long tenantId, String resourceId) {
            return new ToolExecutionContext(userId, tenantId, source, resourceType, resourceId);
        }
    }

    /** 每次调用的文本和工具快照。直接生成对象时可向支持的模型请求原生 JSON 格式。 */
    record Input(String prompt, List<AgentTool> tools, boolean jsonObjectOutput, Phase phase) {
        public Input(String prompt, List<AgentTool> tools) { this(prompt, tools, false); }
        public Input(String prompt, List<AgentTool> tools, boolean jsonObjectOutput) {
            this(prompt, tools, jsonObjectOutput, new Phase("default", "", null, null));
        }

        public Input {
            tools = List.copyOf(tools);
            Objects.requireNonNull(phase);
        }
    }

    /** 工具及最终结论的协议。AUTO 沿用模型原生工具能力，JSON 统一使用显式的决策对象。 */
    enum DecisionProtocol { AUTO, JSON }

    /**
     * code 在当前 Agent 内标识阶段，试跑和运行记录使用该编码。name 仅供管理端展示，不参与模型指令。
     * 空预算沿用 Agent 或模型设置，协议由业务按验证结果声明。
     */
    record Phase(String code, String name, String instructions, Integer timeoutSeconds, Integer maxOutputTokens,
                 DecisionProtocol protocol) {
        /** 声明可预览阶段的中文名称，沿用底座的原生工具优先策略。 */
        public Phase(String code, String name, String instructions, Integer timeoutSeconds, Integer maxOutputTokens) {
            this(code, name, instructions, timeoutSeconds, maxOutputTokens, DecisionProtocol.AUTO);
        }

        /** 兼容尚未提供名称的业务定义，使用编码作为显示名称。 */
        public Phase(String code, String instructions, Integer timeoutSeconds, Integer maxOutputTokens, DecisionProtocol protocol) {
            this(code, code, instructions, timeoutSeconds, maxOutputTokens, protocol);
        }

        /** 兼容不指定名称和协议的运行阶段。 */
        public Phase(String code, String instructions, Integer timeoutSeconds, Integer maxOutputTokens) {
            this(code, instructions, timeoutSeconds, maxOutputTokens, DecisionProtocol.AUTO);
        }

        public Phase {
            if (code == null || !code.matches("[a-z][a-z0-9-]{0,31}") || name == null || name.isBlank() || instructions == null
                    || (timeoutSeconds != null && timeoutSeconds < 1) || (maxOutputTokens != null && maxOutputTokens < 1)
                    || protocol == null) {
                throw new IllegalArgumentException("Agent 阶段配置无效");
            }
        }
    }
}
