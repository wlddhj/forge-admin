package com.forge.modules.workflow.framework.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool.NoArguments;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/** 流程模块声明取证范围和结论格式；模型、预算、结果校验与运行记录由底座管理。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowDiagnosisAgentAdapter implements InstanceDiagnosisAgent,
        AgentDefinition<InstanceDiagnosisAgent.EvidenceAccess, WorkflowDiagnosisAgentAdapter.Answer> {
    static final String CODE = McpReceiptSource.AGENT_CODE;
    static final String SOURCE = McpReceiptSource.SOURCE;
    private static final List<TypedReadTool<NoArguments, Evidence>> TOOLS = List.of(
            new TypedReadTool<>(Tool.TERMINAL_DELIVERIES.name(), "终态投递记录", "workflow",
                    "查询当前实例的终态投递、状态和证据编号", NoArguments.class, Evidence.class),
            new TypedReadTool<>(Tool.CALLBACK_SUBSCRIPTIONS.name(), "终态回调订阅", "workflow",
                    "查询当前流程启用的终态回调订阅", NoArguments.class, Evidence.class),
            new TypedReadTool<>(Tool.APPROVAL_TIMELINE.name(), "流程审批时间线", "workflow",
                    "读取当前实例的待处理节点、等待时间和近期审批动作", NoArguments.class, Evidence.class));

    private static final Phase DIAGNOSIS = new Phase("diagnosis", "排查回调异常", """
            当前实例已结束。请查明终态 Webhook 与外部业务状态未同步之间的关系。
            先查询终态投递。如果已有失败或成功投递，可据此结束。没有投递记录时，继续核对回调订阅。
            如果投递记录可能属于较早的终态事件，选择 DELIVERY_NEEDS_VERIFICATION。
            每轮只能选择一个工具，每个工具最多调用一次。
            最终答案文本仅包含一个 JSON 对象，省略 Markdown 包裹。例如 {"focus":"DELIVERY_FAILED","evidence":["D1"]}。
            focus 从 DELIVERY_FAILED、DELIVERY_SUCCEEDED、DELIVERY_NEEDS_VERIFICATION、NO_DELIVERY_RECORD、
            NO_MATCHING_SUBSCRIPTION 中选择。evidence 是最多五个工具返回的编号。
            没有投递记录时 evidence 为空数组。成功投递表示接收端已响应。
            """, 35, 1600, DecisionProtocol.JSON);
    private static final Phase PROGRESS = new Phase("approval-progress", "核查审批进度", """
            当前实例尚未结束。先调用 APPROVAL_TIMELINE，然后引用能说明当前进度的记录。
            最终答案文本使用 {"focus":"APPROVAL_PROGRESS","evidence":["T1"]} 的结构。
            evidence 最多五条，优先引用待处理节点，再引用对排查有用的近期审批动作。
            """, 20, 800, DecisionProtocol.JSON);
    private static final Spec SPEC = new Spec(CODE, "流程异常排查", SOURCE, "workflow-instance",
            "用已核验的审批时间线或终态投递记录说明流程异常。",
            // 回执进入 2B 授权目录，只有人工查询会绑定它。自动诊断和批量诊断仍只构建本地工具。
            Stream.concat(TOOLS.stream().map(TypedReadTool::definition), Stream.of(McpReceiptSource.TOOL)).toList(),
            2, 1, 35);
    private final ObjectProvider<AgentRuntime> runtimeProvider;

    /** 模型结论，引用最多五条已读取的证据；证据真实性由工作流规则进一步校验。 */
    public record Answer(Focus focus, @JsonProperty("evidence") List<String> references) {
        public Answer {
            Objects.requireNonNull(focus);
            references = List.copyOf(references);
            if (references.size() > 5 || references.stream().anyMatch(id -> !id.matches("[DT][1-9][0-9]*"))) {
                throw new IllegalArgumentException("无效的流程证据编号");
            }
        }
    }

    @Override public Spec spec() { return SPEC; }

    @Override
    public Application application() {
        // 排查资格与实例访问权限分开判断。实例范围由批量诊断提交入口逐条复核。
        if (!WorkflowPermissionSupport.canDiagnose()) return null;
        return new Application("流程批量诊断", "选择多个流程实例，逐条核查审批进度或回调异常。",
                Set.of("workflow:instance:list", "workflow:instance:query", "workflow:callback:query"));
    }

    /** 与执行入口共用阶段定义，预览只读取时限、协议和输出上限。 */
    @Override public List<Phase> phases() { return List.of(DIAGNOSIS, PROGRESS); }

    @Override public Class<Answer> resultType() { return Answer.class; }

    @Override
    public Input prepare(EvidenceAccess access, ToolExecutionContext scope) {
        var tools = TOOLS.stream()
                .filter(tool -> access.ongoing() == Tool.APPROVAL_TIMELINE.name().equals(tool.definition().code()))
                .<AgentTool>map(tool -> tool.bindOnce(scope, params -> {
                    Evidence evidence = access.read().apply(Tool.valueOf(tool.definition().code()));
                    return new TypedReadTool.Output<>(evidence.modelData(), evidence, evidence.summary());
                })).toList();
        return access.ongoing() ? new Input("核验当前实例的审批进度。", tools, false, PROGRESS)
                : new Input("排查当前实例的终态回调投递及订阅。", tools, false, DIAGNOSIS);
    }

    @Override
    public Completion verifyResult(EvidenceAccess access, Answer answer, List<ToolObservation> evidence) {
        String summary = access.verifiedSummary().apply(toConclusion(answer), toObservations(evidence));
        return summary == null ? Completion.reject() : Completion.accept(summary);
    }

    @Override
    public Investigation investigate(Scope scope, EvidenceAccess access) {
        AgentRuntime runtime = runtimeProvider.getIfAvailable();
        if (runtime == null) { return null; }
        try {
            // 诊断服务已校验实例和角色，底座使用当前身份绑定封闭的取证回调。
            var result = runtime.runOn(this, scope.instanceId(), () -> access);
            Conclusion conclusion = result.status() == AgentOutcome.Status.SUCCEEDED ? toConclusion(result.value()) : null;
            return new Investigation(result.runId(), conclusion, toObservations(result.observations()));
        } catch (RuntimeException e) {
            log.warn("流程诊断 Agent 无法运行 errorType={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static Conclusion toConclusion(Answer answer) {
        return new Conclusion(answer.focus(), answer.references());
    }

    private static List<Observation> toObservations(List<ToolObservation> evidence) {
        return evidence.stream().flatMap(observation -> TOOLS.stream()
                .map(tool -> tool.evidence(observation)).filter(Objects::nonNull)
                .map(value -> new Observation(Tool.valueOf(observation.toolName()), value))).toList();
    }
}
