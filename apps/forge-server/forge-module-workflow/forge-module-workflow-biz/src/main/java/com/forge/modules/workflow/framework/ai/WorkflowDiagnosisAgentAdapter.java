package com.forge.modules.workflow.framework.ai;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool.NoArguments;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** 流程模块声明取证范围和结论格式；模型、预算、结果校验与运行记录由底座管理。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowDiagnosisAgentAdapter implements InstanceDiagnosisAgent,
        AgentDefinition<InstanceDiagnosisAgent.EvidenceAccess, WorkflowDiagnosisAgentAdapter.Answer> {
    static final String CODE = "workflow-callback-diagnosis";
    static final String SOURCE = "workflow.diagnosis";
    private static final List<TypedReadTool<NoArguments, Evidence>> TOOLS = List.of(
            new TypedReadTool<>(Tool.TERMINAL_DELIVERIES.name(), "终态投递记录", "workflow",
                    "查询当前实例的终态投递、状态和证据编号", NoArguments.class, Evidence.class),
            new TypedReadTool<>(Tool.CALLBACK_SUBSCRIPTIONS.name(), "终态回调订阅", "workflow",
                    "查询当前流程启用的终态回调订阅", NoArguments.class, Evidence.class));

    private static final Phase DIAGNOSIS = new Phase("diagnosis", """
            当前实例已结束。请查明终态 Webhook 与外部业务状态未同步之间的关系。
            先查询终态投递。如果已有失败或成功投递，可据此结束。没有投递记录时，继续核对回调订阅。
            如果投递记录可能属于较早的终态事件，选择 DELIVERY_NEEDS_VERIFICATION。
            每轮只能选择一个工具，每个工具最多调用一次。
            最终答案文本仅包含一个 JSON 对象，省略 Markdown 包裹。例如 {"focus":"DELIVERY_FAILED","evidence":["D1"]}。
            focus 从 DELIVERY_FAILED、DELIVERY_SUCCEEDED、DELIVERY_NEEDS_VERIFICATION、NO_DELIVERY_RECORD、
            NO_MATCHING_SUBSCRIPTION 中选择。evidence 是最多五个工具返回的编号。
            没有投递记录时 evidence 为空数组。成功投递表示接收端已响应。
            """, 35, 1600, DecisionProtocol.JSON);
    private static final Spec SPEC = new Spec(CODE, "流程异常排查", SOURCE, "workflow-instance",
            "基于实际证据说明流程结束后业务未同步的排查结论。",
            TOOLS.stream().map(TypedReadTool::definition).toList(), 2, 1, 35);
    private final ObjectProvider<AgentRuntime> runtimeProvider;

    /** 模型结论，引用最多五条已读取的证据；证据真实性由工作流规则进一步校验。 */
    public record Answer(Focus focus, @JsonProperty("evidence") List<String> references) {
        public Answer {
            Objects.requireNonNull(focus);
            references = List.copyOf(references);
            if (references.size() > 5 || references.stream().anyMatch(id -> !id.matches("D[1-9][0-9]*"))) {
                throw new IllegalArgumentException("无效的投递证据编号");
            }
        }
    }

    @Override public Spec spec() { return SPEC; }
    @Override public Class<Answer> resultType() { return Answer.class; }

    @Override
    public Input prepare(EvidenceAccess access, ToolExecutionContext scope) {
        var tools = TOOLS.stream().<AgentTool>map(tool -> tool.bindOnce(scope, params -> {
                    Evidence evidence = access.read().apply(Tool.valueOf(tool.definition().code()));
                    return new TypedReadTool.Output<>(evidence.modelData(), evidence, evidence.summary());
                })).toList();
        return new Input("排查当前实例的终态回调投递及订阅。", tools, false, DIAGNOSIS);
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
