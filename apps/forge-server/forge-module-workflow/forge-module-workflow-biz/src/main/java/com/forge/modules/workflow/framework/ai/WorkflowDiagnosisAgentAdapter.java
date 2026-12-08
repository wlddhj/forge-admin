package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunRequest;
import com.forge.modules.ai.api.agent.AgentRunResult;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** 将工作流的取证工具与结论格式转换为 AI 模块公开的运行契约。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowDiagnosisAgentAdapter implements InstanceDiagnosisAgent {

    static final String CODE = "workflow-callback-diagnosis";
    static final String SOURCE = "workflow.diagnosis";
    private static final String RESOURCE = "workflow-instance";
    private static final int MAX_REFERENCES = 5;

    private final ObjectProvider<AgentRuntime> runtimeProvider;
    private final ObjectMapper objectMapper;

    /** 使用已授权的工作流范围查证，缺少 AI 运行时则交回工作流执行规则诊断。 */
    @Override
    public Investigation investigate(Scope scope, Function<Tool, Evidence> readEvidence) {
        AgentRuntime runtime = runtimeProvider.getIfAvailable();
        if (runtime == null) {
            return null;
        }
        ToolExecutionContext context = new ToolExecutionContext(scope.userId(), scope.tenantId(),
                SOURCE, RESOURCE, scope.instanceId());
        Set<Tool> used = ConcurrentHashMap.newKeySet();
        List<AgentTool> tools = EnumSet.allOf(Tool.class).stream()
                .<AgentTool>map(tool -> new DiagnosisTool(tool, context, used, readEvidence))
                .toList();
        AgentRunResult result;
        try {
            result = runtime.run(new AgentRunRequest(CODE, "排查当前实例的终态回调投递及订阅。", context, tools));
        } catch (RuntimeException e) {
            log.warn("流程诊断 Agent 无法运行 errorType={}", e.getClass().getSimpleName());
            return null;
        }

        List<Observation> observations = new ArrayList<>();
        for (var observation : result.observations()) {
            if (observation.value() instanceof Evidence evidence) {
                observations.add(new Observation(Tool.valueOf(observation.toolName()), evidence));
            }
        }
        Conclusion conclusion = "SUCCEEDED".equals(result.status()) ? decodeConclusion(result.answer()) : null;
        return new Investigation(result.runId(), conclusion, List.copyOf(observations));
    }

    private Conclusion decodeConclusion(String answer) {
        if (answer == null) {
            return null;
        }
        try {
            JsonNode result = objectMapper.readTree(answer);
            JsonNode references = result.path("evidence");
            if (!references.isArray() || references.size() > MAX_REFERENCES) {
                return null;
            }
            List<String> evidence = new ArrayList<>();
            for (JsonNode reference : references) {
                if (!reference.isTextual()) {
                    return null;
                }
                evidence.add(reference.asText());
            }
            return new Conclusion(Focus.valueOf(result.path("focus").asText("")), List.copyOf(evidence));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 工具只接受固定资源范围和空模型参数，工作流查询可安全移至工具线程执行。 */
    private record DiagnosisTool(Tool tool, ToolExecutionContext scope, Set<Tool> used,
                                 Function<Tool, Evidence> readEvidence) implements AgentTool {

        @Override
        public String name() {
            return tool.name();
        }

        @Override
        public String description() {
            return switch (tool) {
                case TERMINAL_DELIVERIES -> "查询当前实例的终态投递、状态码、重试次数和证据编号";
                case CALLBACK_SUBSCRIPTIONS -> "查询当前流程匹配且启用的终态回调订阅";
            };
        }

        @Override
        public Map<String, String> parameterSpec() {
            return Map.of();
        }

        @Override
        public Object execute(Map<String, Object> args) {
            throw new IllegalArgumentException("流程诊断工具需要业务范围");
        }

        @Override
        public AgentToolOutput execute(Map<String, Object> args, ToolExecutionContext context) {
            if (!scope.equals(context) || !args.isEmpty() || !used.add(tool)) {
                throw new IllegalArgumentException("流程诊断工具调用超出授权范围");
            }
            Evidence evidence = readEvidence.apply(tool);
            return new AgentToolOutput(evidence.modelData(), evidence, evidence.summary());
        }
    }
}
