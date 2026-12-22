package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.AgentEvents.TeamTask;
import com.forge.modules.ai.agent.TeamEvidence;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.ApprovalToolJournal;
import com.forge.modules.ai.agent.kernel.AgentGraphDefinition;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.kernel.MysqlCheckpointSaver;
import com.forge.modules.ai.agent.kernel.RunScopedCache;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.TeamToolPolicy;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.team.TeamToolMode;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiModelConfig;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.CompileConfig;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.RunnableConfig;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.AsyncEdgeAction;
import org.bsc.langgraph4j.checkpoint.Checkpoint;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Supervisor 调度式多 Agent 协作图（并行分派版）：
 * multimodal → supervisor（批量分派 calls[]，兼容单分派）→ expert_pool（独立专家子图并行执行，
 * 并发度 forge.ai.agent.expert-parallelism）→ supervisor 循环 → summary（流式总结）。
 * 专家为运行时构建的子图（decide→approval→tools 循环→report），独立 checkpoint 线程
 * （run-{runId}-exp-{round}-{i}）：中断恢复时已完成专家凭 EXPERT_DONE 标记跳过重跑，
 * 结构化分工按同批依赖逐项放行。审批只作用于本次冻结的中断位置，新解锁的成员单独提审。
 */
@Slf4j
@Component
public class SupervisorTeamGraph implements AgentGraphDefinition {

    public static final String GRAPH_KEY = "team-supervisor";
    public static final String NODE_MULTIMODAL = MultimodalSupport.NODE_MULTIMODAL;
    public static final String NODE_SUPERVISOR = "supervisor";
    public static final String NODE_EXPERT_POOL = "expert_pool";
    public static final String NODE_EXPERT_DECIDE = "expert_decide";
    public static final String NODE_EXPERT_APPROVAL = "expert_approval";
    /** 仅记录专家实际收到的审批决定，不改变子图节点和检查点。 */
    private static final String EVENT_EXPERT_RESUME = "expert_resume";

    /** 专家工具组并行等待上限（分钟） */
    private static final long EXPERT_TOOL_WAIT_MINUTES = 5;
    /** 专家子图整图等待上限（分钟，含多轮 LLM/工具） */
    private static final long EXPERT_SUBGRAPH_WAIT_MINUTES = 10;
    public static final String NODE_EXPERT_TOOLS = "expert_tools";
    public static final String NODE_EXPERT_REPORT = "expert_report";
    public static final String NODE_SUMMARY = "summary";

    private static final String KEY_SUPERVISOR = "supervisor";
    private static final String KEY_SUMMARY = "summary";

    /** 子图内：专家最终汇报文本（expert_pool 读取后并入 AGENT_REPORTS） */
    private static final String SUB_REPORT = "subReport";
    /** 子图内：分派上下文（独立于外层，避免并行专家互染） */
    /** 专家子图的冻结分派。审批预览从同一检查点读取专家身份。 */
    public static final String SUB_DISPATCH = "subDispatch";
    /** 子图确认交付，驳回、跳过、未产出结论时保持关闭。 */
    static final String SUB_DELIVERED = "taskDelivered";

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;
    private final DecisionJsonParser decisionJsonParser;
    private final MultimodalSupport multimodalSupport;
    private final com.forge.modules.ai.agent.tools.TableSchemaInspector tableSchemaInspector;
    private final com.forge.modules.ai.agent.tools.TableColumnSchemaCache tableColumnSchemaCache;
    private final PromptBudgeter promptBudgeter;
    private final NativeToolCalling nativeToolCalling;
    private final com.forge.modules.ai.agent.AgentProperties agentProperties;
    private final Executor agentExecutor;
    private final ToolParallelExecutor toolParallelExecutor;
    private final com.forge.modules.ai.config.AiModuleConfig aiModuleConfig;

    public SupervisorTeamGraph(LlmClient llmClient,
                               ObjectMapper objectMapper,
                               DecisionJsonParser decisionJsonParser,
                               MultimodalSupport multimodalSupport,
                               com.forge.modules.ai.agent.tools.TableSchemaInspector tableSchemaInspector,
                               com.forge.modules.ai.agent.tools.TableColumnSchemaCache tableColumnSchemaCache,
                               PromptBudgeter promptBudgeter,
                               NativeToolCalling nativeToolCalling,
                               com.forge.modules.ai.agent.AgentProperties agentProperties,
                               @Qualifier("agentExecutor") Executor agentExecutor,
                               ToolParallelExecutor toolParallelExecutor,
                               com.forge.modules.ai.config.AiModuleConfig aiModuleConfig) {
        this.llmClient = llmClient;
        this.objectMapper = objectMapper;
        this.decisionJsonParser = decisionJsonParser;
        this.multimodalSupport = multimodalSupport;
        this.tableSchemaInspector = tableSchemaInspector;
        this.tableColumnSchemaCache = tableColumnSchemaCache;
        this.promptBudgeter = promptBudgeter;
        this.nativeToolCalling = nativeToolCalling;
        this.agentProperties = agentProperties;
        this.agentExecutor = agentExecutor;
        this.toolParallelExecutor = toolParallelExecutor;
        this.aiModuleConfig = aiModuleConfig;
    }

    @Override
    public String graphKey() {
        return GRAPH_KEY;
    }

    @Override
    public StateGraph<AgentGraphState> build(AgentGraphContext ctx) throws org.bsc.langgraph4j.GraphStateException {
        if (ctx.getTeam() == null || ctx.getTeamMembers() == null) {
            throw new BusinessException("team-supervisor 图需要团队上下文");
        }
        return new StateGraph<>(AgentGraphState::new)
                .addNode(NODE_MULTIMODAL, multimodalSupport.node(ctx))
                .addNode(NODE_SUPERVISOR, supervisorNode(ctx))
                .addNode(NODE_EXPERT_POOL, expertPoolNode(ctx))
                .addNode(NODE_SUMMARY, summaryNode(ctx))
                .addEdge(StateGraph.START, NODE_MULTIMODAL)
                .addEdge(NODE_MULTIMODAL, NODE_SUPERVISOR)
                .addConditionalEdges(NODE_SUPERVISOR, AsyncEdgeAction.edge_async(state -> {
                    Map<?, ?> decision = state.value(AgentGraphState.DECISION)
                            .map(v -> (Map<?, ?>) v).orElse(Map.of());
                    int rounds = state.value(AgentGraphState.STEPS).map(v -> (Integer) v).orElse(0);
                    int maxRounds = ctx.getAgentConfig().getMaxSteps() == null ? 6 : ctx.getAgentConfig().getMaxSteps();
                    if ("dispatch".equals(decision.get("action")) && rounds >= maxRounds) {
                        // 轮次达上限强制收束:可见提示(不再静默)
                        ctx.emit(AgentEvents.Type.STEP_END, NODE_SUPERVISOR, "调度决策", Map.of(
                                "seq", ctx.nextSeq(), "status", "SKIPPED", "round", rounds,
                                "output", "已达最大调度轮次 " + maxRounds + ",基于现有汇报总结回答"));
                    }
                    return "dispatch".equals(decision.get("action")) && rounds < maxRounds
                            ? "experts" : "summary";
                }), Map.of("experts", NODE_EXPERT_POOL, "summary", NODE_SUMMARY))
                .addEdge(NODE_EXPERT_POOL, NODE_SUPERVISOR)
                .addEdge(NODE_SUMMARY, StateGraph.END);
    }

    // ========== Supervisor 调度节点 ==========

    /** 成员条目：成员配置 + 引用的 Agent 配置（Agent 不存在/未启用时为 null） */
    private record MemberEntry(AiAgentTeamMember member, AiAgentConfig agent, TeamToolPolicy policy) {
    }

    /** 成员索引（run 级批量构建一次，存 ctx 属性缓存整 run 复用，消灭循环内查库） */
    @SuppressWarnings("unchecked")
    private Map<String, MemberEntry> memberIndex(AgentGraphContext ctx) {
        return (Map<String, MemberEntry>) ctx.computeAttachmentIfAbsent("memberIndex", () -> {
            RunScopedCache runCache = ctx.getRunCache();
            Map<String, MemberEntry> index = new LinkedHashMap<>();
            for (AiAgentTeamMember m : ctx.getTeamMembers()) {
                AiAgentConfig agent = runCache.agent(m.getAgentId());
                if (agent != null && agent.getStatus() != null && agent.getStatus() == 1) {
                    var role = TeamToolPolicy.read(m.getAllowedTools());
                    // 固定分派时的有效交集。旧检查点的继承语义仍由 allowedToolsOf 处理。
                    if (!ctx.getTeamTools().isEmpty()) {
                        boolean receiving = ctx.structuredTeam()
                                && !ctx.getTaskPlan().rule(m.getAgentId()).inputAgentIds().isEmpty();
                        var names = ctx.toolsFor(agent.getId()).availableTools(role.filter()).stream()
                                .map(AgentTool::name).filter(name -> !receiving || !TeamEvidence.external(name)).toList();
                        role = new TeamToolPolicy(names.isEmpty() ? TeamToolMode.NONE : TeamToolMode.SELECTED, names);
                    }
                    index.put(agent.getAgentCode(), new MemberEntry(m, agent, role));
                }
            }
            return index;
        });
    }

    private AsyncNodeAction<AgentGraphState> supervisorNode(AgentGraphContext ctx) {
        return AsyncNodeAction.node_async(state -> {
            checkPlan(ctx, state);
            if (state.value(TeamRecovery.QUEUES).isPresent()) return TeamRecovery.dispatch(ctx, state);
            AiModelConfig model = ctx.getNodeModels().get(KEY_SUPERVISOR);
            if (model == null) {
                throw new BusinessException("Supervisor 节点未绑定模型（团队 model_bindings.supervisor）");
            }
            int seq = ctx.nextSeq();
            int rounds = state.value(AgentGraphState.STEPS).map(v -> (Integer) v).orElse(0);
            ctx.emit(AgentEvents.Type.STEP_START, NODE_SUPERVISOR, "调度决策", Map.of(
                    "seq", seq, "model", model.getModelName(), "round", rounds + 1));
            long start = System.currentTimeMillis();

            Map<String, MemberEntry> index = memberIndex(ctx);
            if (index.isEmpty()) {
                throw new BusinessException("团队没有可用成员（成员引用的 Agent 均不存在或未启用）");
            }
            Map<String, Object> decision;
            try {
                decision = decideSupervisor(ctx, state, model, index, 0);
            } catch (RuntimeException e) {
                if (ctx.structuredTeam() && e instanceof BusinessException denied && Integer.valueOf(403).equals(denied.getCode())) {
                    throw denied;
                }
                // 已有专家汇报时软着陆：降级走总结节点基于汇报作答，避免调度模型一次失败拖死整 run
                List<?> reports = state.value(AgentGraphState.AGENT_REPORTS)
                        .map(v -> (List<?>) v).orElse(List.of());
                if (reports.isEmpty()) {
                    throw e;
                }
                ctx.emit(AgentEvents.Type.STEP_END, NODE_SUPERVISOR, "调度决策", Map.of(
                        "seq", seq, "status", "SKIPPED", "round", rounds + 1,
                        "output", "调度模型调用失败，基于已收集的专家汇报降级总结: "
                                + decisionJsonParser.truncate(String.valueOf(e.getMessage()))));
                Map<String, Object> fallback = new LinkedHashMap<>();
                fallback.put("action", "final");
                return Map.of(
                        AgentGraphState.DECISION, fallback,
                        AgentGraphState.STEPS, rounds + 1);
            }
            ChatResponse last = (ChatResponse) decision.remove("__response");
            ctx.emit(AgentEvents.Type.STEP_END, NODE_SUPERVISOR, "调度决策", Map.of(
                    "seq", seq, "status", "SUCCESS", "round", rounds + 1,
                    "output", decisionJsonParser.truncate(String.valueOf(decision.get("__raw"))),
                    "tokensIn", last != null ? nullToZero(last.getInputTokens()) : 0,
                    "tokensOut", last != null ? nullToZero(last.getOutputTokens()) : 0,
                    "durationMs", System.currentTimeMillis() - start,
                    "modelId", last != null && last.getModelId() != null ? last.getModelId() : model.getId()));
            decision.remove("__raw");

            if ("final".equals(decision.get("action"))) {
                return Map.of(
                        AgentGraphState.DECISION, decision,
                        AgentGraphState.STEPS, rounds + 1,
                        // 结构化调度只知道各项交付状态。汇报正文只交给最终总结节点。
                        AgentGraphState.SUPERVISOR_ANSWER, ctx.structuredTeam() && hasReports(state)
                                ? "" : String.valueOf(decision.get("answer")));
            }
            // 批量/单条分派统一构建队列（独立子任务并行执行）
            List<Map<String, Object>> queue = buildDispatchQueue(decision, index);
            if (queue.isEmpty()) {
                throw new BusinessException("分派的专家不在团队清单内: " + decision.get("agent"));
            }
            int round = state.value(AgentGraphState.EXPERT_ROUND).map(v -> (Integer) v).orElse(0);
            for (int i = 0; i < queue.size(); i++) {
                var dispatch = queue.get(i);
                var task = new TeamTask(round + 1, i + 1, str(dispatch, "agentName"));
                var payload = task.stamp(Map.of(
                        "seq", ctx.nextSeq(), "status", "SUCCESS",
                        "output", "分派给 [" + dispatch.get("agentName") + "]：" + dispatch.get("task"),
                        "agentCode", dispatch.get("agentCode")));
                if (ctx.structuredTeam()) {
                    var rule = ctx.getTaskPlan().rule(asLong(dispatch.get("agentId")));
                    dispatch.put("round", task.round());
                    dispatch.put("assignment", task.assignment());
                    var dependencies = TeamBatch.dependencies(ctx.getTaskPlan(), queue, i);
                    dispatch.put(TeamBatch.DEPENDENCIES, dependencies);
                    if (!dependencies.isEmpty()) payload.put(TeamBatch.DEPENDENCIES, dependencies);
                    dispatch.put("deliverable", rule.deliverable());
                    payload.put("deliverable", rule.deliverable());
                }
                ctx.emit(AgentEvents.Type.STEP_END, NODE_SUPERVISOR, "任务分派", payload);
            }
            return Map.of(
                    AgentGraphState.DECISION, decision,
                    AgentGraphState.STEPS, rounds + 1,
                    AgentGraphState.DISPATCH_QUEUE, queue,
                    AgentGraphState.EXPERT_ROUND, round + 1,
                    AgentGraphState.EXPERT_APPROVAL, "");
        });
    }

    private static boolean hasReports(AgentGraphState state) {
        return !state.<List<?>>value(AgentGraphState.AGENT_REPORTS).orElse(List.of()).isEmpty();
    }

    /** 中断恢复先比对原运行计划，旧检查点也不能因新开启交接而获得输入。 */
    private static void checkPlan(AgentGraphContext ctx, AgentGraphState state) {
        if (!ctx.getTaskPlanVersion().equals(state.value(AgentGraphState.TASK_PLAN_VERSION).orElse(""))) {
            throw new BusinessException(403, "团队分工已变更，请重新发起运行");
        }
    }

    /** 决策 → 分派队列：兼容单分派 {agent,task} 与批量 {calls:[{agent,task},...]} */
    private List<Map<String, Object>> buildDispatchQueue(Map<String, Object> decision,
                                                         Map<String, MemberEntry> index) {
        List<Map<String, Object>> queue = new ArrayList<>();
        if (decision.get("calls") instanceof List<?> calls) {
            for (Object raw : calls) {
                if (raw instanceof Map<?, ?> call) {
                    addDispatch(queue, index, String.valueOf(call.get("agent")),
                            String.valueOf(call.get("task")));
                }
            }
        }
        if (queue.isEmpty()) {
            addDispatch(queue, index, String.valueOf(decision.get("agent")),
                    String.valueOf(decision.get("task")));
        }
        return queue;
    }

    private void addDispatch(List<Map<String, Object>> queue, Map<String, MemberEntry> index,
                             String agentCode, String task) {
        MemberEntry entry = index.get(agentCode);
        if (entry == null) {
            return;
        }
        Map<String, Object> dispatch = new LinkedHashMap<>();
        dispatch.put("agentId", entry.member().getAgentId());
        dispatch.put("agentCode", entry.agent().getAgentCode());
        dispatch.put("agentName", entry.agent().getAgentName());
        dispatch.put("task", task == null || "null".equals(task) ? "" : task);
        dispatch.put("maxSteps", entry.member().getMaxSteps() == null ? 8 : entry.member().getMaxSteps());
        dispatch.put("allowedTools", entry.policy().codes());
        dispatch.put("toolMode", entry.policy().mode().name());
        queue.add(dispatch);
    }

    private Map<String, Object> decideSupervisor(AgentGraphContext ctx, AgentGraphState state,
                                                 AiModelConfig model, Map<String, MemberEntry> index, int retry) {
        String prompt = buildSupervisorPrompt(ctx, state, index);
        ChatRequest request = new ChatRequest();
        request.setContent(prompt);
        request.setTemperature(0.1);
        ctx.checkModelAccess();
        ChatResponse response = llmClient.chatForDecision(ctx.budgeted(request), model,
                delta -> ctx.emit(AgentEvents.Type.THOUGHT, NODE_SUPERVISOR, "调度决策", Map.of("delta", delta)),
                reasoning -> ctx.emit(AgentEvents.Type.REASONING, NODE_SUPERVISOR, "调度思考", Map.of("delta", reasoning)));
        if (!Boolean.TRUE.equals(response.getSuccess())) {
            throw new BusinessException("Supervisor 模型调用失败: " + response.getErrorMessage());
        }
        Map<String, Object> decision = parseSupervisorDecision(index, response.getContent(), ctx.structuredTeam());
        if (decision == null) {
            log.warn("[team-supervisor] 决策解析失败 retry={} 输出长度={}", retry,
                    response.getContent() == null ? 0 : response.getContent().length());
            if (retry < 1) {
                ChatRequest retryRequest = new ChatRequest();
                retryRequest.setContent(buildSupervisorPrompt(ctx, state, index)
                        + "\n\n注意：上一次输出无法解析为合法 JSON，请务必只输出一个完整合法的 JSON 对象。");
                retryRequest.setTemperature(0.1);
                ctx.checkModelAccess();
                ChatResponse retryResponse = llmClient.chatForDecision(ctx.budgeted(retryRequest), model, null, null);
                if (Boolean.TRUE.equals(retryResponse.getSuccess())) {
                    Map<String, Object> retryDecision = parseSupervisorDecision(index, retryResponse.getContent(), ctx.structuredTeam());
                    if (retryDecision != null) {
                        retryDecision.put("__response", retryResponse);
                        retryDecision.put("__raw", retryResponse.getContent());
                        return retryDecision;
                    }
                }
            }
            if (ctx.structuredTeam()) throw new BusinessException("主管未返回有效的分派或结论");
            if (response.getContent() == null || response.getContent().isBlank()) {
                throw new BusinessException("Supervisor 模型返回空内容（上游超时或限流），请重试");
            }
            decision = new LinkedHashMap<>();
            decision.put("action", "final");
            decision.put("answer", response.getContent());
        }
        decision.put("__response", response);
        decision.put("__raw", response.getContent());
        return decision;
    }

    private String buildSupervisorPrompt(AgentGraphContext ctx, AgentGraphState state,
                                         Map<String, MemberEntry> index) {
        StringBuilder sb = new StringBuilder();
        sb.append(ctx.getAgentConfig().getSystemPrompt()).append('\n');
        sb.append(ctx.getTeamSkillPrompts().getOrDefault(0L, ""));
        sb.append("团队专家清单：\n");
        for (MemberEntry entry : index.values()) {
            sb.append("- code: ").append(entry.agent().getAgentCode())
                    .append(" | 名称: ").append(entry.agent().getAgentName())
                    .append(" | 职责: ").append(entry.member().getMemberRole());
            var names = ctx.toolsFor(entry.agent().getId()).availableTools(entry.policy().filter()).stream()
                    .map(AgentTool::name).toList();
            sb.append(" | 可用工具: ").append(names.isEmpty() ? "无" : String.join(",", names));
            if (ctx.structuredTeam()) {
                var rule = ctx.getTaskPlan().rule(entry.agent().getId());
                var sources = rule.inputAgentIds().stream().map(id -> ctx.getRunCache().agent(id).getAgentCode()).toList();
                sb.append(" | 交付要求: ").append(rule.deliverable())
                        .append(" | 前置成员: ").append(sources.isEmpty() ? "无" : String.join(",", sources));
            }
            sb.append('\n');
        }
        sb.append("用户任务：").append(state.value(AgentGraphState.INPUT)
                .map(String::valueOf).orElse("")).append('\n');
        state.value(AgentGraphState.IMAGE_TEXT)
                .map(String::valueOf).filter(t -> !t.isBlank())
                .ifPresent(t -> sb.append("图片识别结果：").append(t).append('\n'));
        // 结构化团队只将私人参考资料与完整汇报交给总结节点，避免调度模型将正文写入自由任务字段。
        if (ctx.structuredTeam()) {
            var reports = state.<List<?>>value(AgentGraphState.AGENT_REPORTS).orElse(List.of());
            int round = state.<Integer>value(AgentGraphState.EXPERT_ROUND).orElse(0) + 1;
            sb.append("当前调度轮次 ").append(round).append("，上限 ").append(ctx.getTeam().getMaxRounds())
                    .append("，最后一轮只做总结。已分派记录：").append(TeamHandoff.routingSummary(reports))
                    .append("""

                    只输出一个 JSON 对象。把相关的前置成员和接收方一起放入 calls，系统会自动并行执行独立任务，依次交接。
                    {"action":"dispatch","calls":[{"agent":"成员code","task":"具体任务"}]}
                    每批最多八项。前置成员须在本批分派或已在此前轮次交付。不要重复分派已完成的工作，不要附加来源、工具参数或其他字段。
                    工作结束时输出 {"action":"final","answer":"请汇总已交付的结果"}，总结节点会读取可用汇报。
                    尚未分派过且可直接回答时，answer 必须给出最终答复。
                    """);
            return sb.toString();
        }
        // 仅主管读取。专家不获得发起人的完整长期记忆。
        sb.append(ctx.references());
        String memory = state.value(AgentGraphState.CONVERSATION_MEMORY)
                .map(String::valueOf).orElse("");
        String renderedMemory = promptBudgeter.renderMemory(memory);
        if (!renderedMemory.isBlank()) {
            sb.append("先前对话结论（同会话历史，供参考）：\n").append(renderedMemory).append('\n');
        }
        List<?> reports = KnowledgeHistory.reports(state, ctx).records();
        if (!reports.isEmpty()) {
            sb.append("已完成的专家汇报：\n").append(promptBudgeter.renderReports(reports));
        }
        sb.append("""

                请以严格 JSON 输出决策（不要包含其他文字、不要用 markdown 代码块包裹）：
                1. 需要分派专家执行：{"action":"dispatch","calls":[{"agent":"专家code","task":"明确的子任务指令"},...],"thought":"原因"}（多个互相独立的子任务可放在 calls 中一次批量分派，将并行执行；有依赖关系的子任务请分轮分派）
                2. 任务已完成可回答：{"action":"final","answer":"综合所有专家汇报的完整回答"}
                注意：agent 必须取自上述团队专家清单中的 code；信息不足以回答时优先分派专家。
                """);
        return sb.toString();
    }

    /**
     * 解析 Supervisor 决策：dispatch 的 agent 必须在成员清单内（批量时至少一个有效），否则视为解析失败
     */
    private Map<String, Object> parseSupervisorDecision(Map<String, MemberEntry> index, String content, boolean structured) {
        if (content == null) {
            return null;
        }
        for (JsonNode node : decisionJsonParser.extractJsonObjects(content.trim())) {
            String action = node.path("action").asText("");
            if ("dispatch".equals(action)) {
                boolean batch = node.path("calls").isArray() && node.path("calls").size() > 0;
                if (structured) {
                    // 分派顺序决定检查点位置，禁止跳过非法行后悄悄改变编号，或接收模型伪造的输入来源。
                    if (node.has("calls") && (!batch || node.path("calls").size() > TeamTaskPlan.BATCH_LIMIT
                            || node.propertyNames().stream().anyMatch(key -> !"action".equals(key) && !"calls".equals(key)))) {
                        return null;
                    }
                    var calls = batch ? node.path("calls").valueStream().toList() : List.of(node);
                    for (var call : calls) {
                        if (!call.isObject() || !call.path("agent").isString() || !index.containsKey(call.path("agent").asText())
                                || !call.path("task").isString() || call.path("task").asText().isBlank()
                                || call.path("task").asText().length() > 600
                                || call.propertyNames().stream().anyMatch(key -> !("agent".equals(key) || "task".equals(key)
                                || !batch && "action".equals(key)))) return null;
                    }
                }
                if (batch) {
                    boolean anyValid = false;
                    for (JsonNode call : node.path("calls")) {
                        String agent = call.path("agent").asText("");
                        if (!agent.isBlank() && index.containsKey(agent)
                                && !call.path("task").asText("").isBlank()) {
                            anyValid = true;
                            break;
                        }
                    }
                    if (!anyValid) {
                        return null;
                    }
                    Map<String, Object> decision = new LinkedHashMap<>();
                    decision.put("action", "dispatch");
                    decision.put("calls", objectMapper.convertValue(node.path("calls"), List.class));
                    decision.put("thought", node.path("thought").asText(""));
                    return decision;
                }
                String agent = node.path("agent").asText("");
                if (!agent.isBlank() && index.containsKey(agent) && !node.path("task").asText("").isBlank()) {
                    Map<String, Object> decision = new LinkedHashMap<>();
                    decision.put("action", "dispatch");
                    decision.put("agent", agent);
                    decision.put("task", node.path("task").asText());
                    decision.put("thought", node.path("thought").asText(""));
                    return decision;
                }
                return null;
            }
            if ("final".equals(action) && !node.path("answer").asText("").isBlank()) {
                Map<String, Object> decision = new LinkedHashMap<>();
                decision.put("action", "final");
                decision.put("answer", node.path("answer").asText());
                return decision;
            }
        }
        return null;
    }

    // ========== 专家池节点（并行执行专家子图 + 中断聚合 + 恢复分类） ==========

    private AsyncNodeAction<AgentGraphState> expertPoolNode(AgentGraphContext ctx) {
        return AsyncNodeAction.node_async(state -> {
            checkPlan(ctx, state);
            TeamRecovery.authorize(ctx, state);
            var queue = state.<List<Map<String, Object>>>value(AgentGraphState.DISPATCH_QUEUE).orElse(List.of());
            if (queue.isEmpty()) {
                return Map.of();
            }
            int round = state.value(AgentGraphState.EXPERT_ROUND).map(v -> (Integer) v).orElse(0);
            String approval = state.value(AgentGraphState.EXPERT_APPROVAL)
                    .map(String::valueOf).orElse("");
            long start = System.currentTimeMillis();
            // 专家并行执行期间会分配更多序号，收尾仍须关闭原来的专家池步骤。
            int poolSeq = ctx.nextSeq();
            int parallelism = Math.max(1, agentProperties.getExpertParallelism());
            ctx.emit(AgentEvents.Type.STEP_START, NODE_EXPERT_POOL, "专家池", Map.of(
                    "seq", poolSeq, "experts", queue.size(), "round", round,
                    "parallelism", parallelism));

            Long tenant = ctx.getTenantId() == null ? TenantContextHolder.getTenantId() : ctx.getTenantId();
            var edges = TeamBatch.verify(ctx.getTaskPlan(), queue);
            var results = TeamBatch.run(edges, parallelism, agentExecutor,
                    ctx.limitWait(Duration.ofMinutes(EXPERT_SUBGRAPH_WAIT_MINUTES)),
                    (index, completed) -> AgentApprovalQueue.withTenant(tenant, () -> runAssignment(
                            ctx, state, queue.get(index), round, index, approval, completed)));

            // 原队列下标决定子图键、展示编号和汇报顺序，不能采用完成顺序。审批前不改变父图快照。
            var reports = new ArrayList<>(state.<List<Map<String, Object>>>value(AgentGraphState.AGENT_REPORTS)
                    .orElse(List.of()));
            List<String> interruptDetails = new ArrayList<>();
            for (int index = 0; index < results.size(); index++) {
                var result = results.get(index);
                if (result == null) {
                    saveWaiting(ctx, state, queue.get(index), subThreadId(ctx.getRunId(), round, index));
                } else if (result.interrupted()) {
                    interruptDetails.add(result.interruptDetail());
                } else {
                    reports.add(result.report());
                }
            }
            // 任一专家待审批：聚合详情中断整图（已完成专家的 EXPERT_DONE 标记已写入，恢复时不重跑）
            if (!interruptDetails.isEmpty()) {
                String detail = String.join("\n\n", interruptDetails);
                ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_POOL, "专家池", Map.of(
                        "seq", poolSeq, "status", "INTERRUPTED", "round", round, "parallelism", parallelism,
                        "output", "工具调用等待人工确认：" + detail));
                throw new org.bsc.langgraph4j.GraphInterruptException(
                        RunnableConfig.builder().threadId("run-" + ctx.getRunId()).build(),
                        "专家工具调用需要人工确认（本次决定仅适用于以下待确认专家）：\n" + detail);
            }
            ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_POOL, "专家池", Map.of(
                    "seq", poolSeq, "status", "SUCCESS", "round", round, "parallelism", parallelism,
                    "calls", reports.size(), "durationMs", System.currentTimeMillis() - start));
            return Map.of(
                    AgentGraphState.AGENT_REPORTS, reports,
                    AgentGraphState.DISPATCH_QUEUE, new ArrayList<>(),
                    AgentGraphState.EXPERT_APPROVAL, "");
        });
    }

    /** 等待上游审批的分派仅保存未开始的子图入口。预览能逐项核实队列，但不会把它纳入本次审批。 */
    private void saveWaiting(AgentGraphContext ctx, AgentGraphState state, Map<?, ?> dispatch, String thread) throws Exception {
        var saver = ctx.subSaver(thread);
        var config = RunnableConfig.builder().threadId(thread).build();
        if (saver.get(config).isEmpty()) {
            saver.put(config, Checkpoint.builder().nodeId(StateGraph.START).nextNodeId(NODE_EXPERT_DECIDE)
                    .state(subInitialState(state, dispatch)).build());
        }
    }

    /** 租约丢失或执行结果不明不能降格为普通失败。结构化分派的普通失败会保留，审批恢复时不重试。 */
    private TeamBatch.Result runAssignment(AgentGraphContext ctx, AgentGraphState state, Map<?, ?> dispatch,
                                           int round, int index, String approval, List<Map<String, Object>> completed) {
        String threadKey = subThreadId(ctx.getRunId(), round, index);
        var task = new TeamTask(round, index + 1, str(dispatch, "agentName"));
        ctx.remainingBudget();
        try {
            return runExpertSubgraph(ctx, dispatch, threadKey, approval, state, task, completed);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            if (e instanceof InterruptedException || AgentApprovalResumer.findCause(e, ApprovalToolJournal.UncertainResult.class)
                    || AgentApprovalResumer.findCause(e, AgentApprovalQueue.LeaseLost.class)
                    || AgentApprovalResumer.findCause(e, DataAccessException.class)) {
                throw new CompletionException(e);
            }
            log.error("专家子图执行失败 threadKey={}", threadKey, e);
            var report = degradedReport(dispatch, ctx.structuredTeam()
                    ? "成员执行失败，未取得交付" : "专家执行异常: " + e.getMessage());
            if (state.<Boolean>value(TeamRecovery.ELIGIBLE).orElse(false)) {
                TeamRecovery.failedDecision(report, dispatch, e);
            }
            if (ctx.structuredTeam()) ctx.subSaver(threadKey).markDone(threadKey, report);
            ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_REPORT, "专家执行失败", task.stamp(Map.of(
                    "seq", ctx.nextSeq(), "status", "FAILED")));
            return new TeamBatch.Result(report, null);
        }
    }

    /** 由外层检查点定位本轮子图，审批预览与执行恢复必须使用同一线程编号。 */
    public static String subThreadId(Long runId, int round, int index) {
        return "run-" + runId + "-exp-" + round + "-" + index;
    }

    /** 展示或确认团队工具前按执行时的规则核对分工、沿用证据及同批和跨轮上游，不产生步骤或模型调用。 */
    public static void verifyApprovalInputs(AgentGraphContext ctx, AgentGraphState outer,
                                            List<Map<String, Object>> completed, Map<?, ?> dispatch) {
        checkPlan(ctx, outer);
        if (!ctx.structuredTeam()) return;
        TeamRecovery.authorize(ctx, outer);
        var queue = outer.<List<Map<String, Object>>>value(AgentGraphState.DISPATCH_QUEUE).orElseThrow();
        TeamBatch.verify(ctx.getTaskPlan(), queue);
        int round = outer.<Integer>value(AgentGraphState.EXPERT_ROUND).orElseThrow();
        new TeamHandoff(ctx, outer, asLong(dispatch.get("agentId")), round, dispatch, completed).requireReadable();
    }

    /** 冻结外层审批所覆盖的专家检查点，使中途再次中断的专家必须等待新的审批。 */
    public static Map<String, String> approvalTargets(AgentGraphContext ctx, AgentGraphState outer) {
        var targets = new LinkedHashMap<String, String>();
        pendingExperts(ctx, outer).forEach((thread, checkpoint) -> targets.put(thread, checkpoint.getId()));
        return targets;
    }

    /** 待办和恢复使用同一组中断检查点。并行完成的其他专家不能覆盖待审批人的工具、参数及风险。 */
    public static String approvalDetails(AgentGraphContext ctx, AgentGraphState outer, ObjectMapper json) {
        var details = new ArrayList<String>();
        for (var checkpoint : pendingExperts(ctx, outer).values()) {
            var state = new AgentGraphState(checkpoint.getState());
            var dispatch = state.<Map<?, ?>>value(SUB_DISPATCH).orElseThrow();
            var tools = ctx.toolsFor(asLong(dispatch.get("agentId")));
            details.add("专家 [" + Objects.toString(dispatch.get("agentName"), "专家") + "]\n"
                    + GraphSupport.describePendingCalls(state, json, tools));
        }
        return details.isEmpty() ? null : "本次决定将应用于以下全部待确认专家。\n" + String.join("\n\n", details);
    }

    private static Map<String, Checkpoint> pendingExperts(AgentGraphContext ctx, AgentGraphState outer) {
        var targets = new LinkedHashMap<String, Checkpoint>();
        int round = outer.<Integer>value(AgentGraphState.EXPERT_ROUND).orElse(0);
        int count = outer.<List<?>>value(AgentGraphState.DISPATCH_QUEUE).orElse(List.of()).size();
        for (int i = 0; i < count; i++) {
            String thread = subThreadId(ctx.getRunId(), round, i);
            var config = RunnableConfig.builder().threadId(thread).build();
            ctx.subSaver(thread).get(config).filter(cp -> NODE_EXPERT_APPROVAL.equals(cp.getNextNodeId()))
                    .ifPresent(cp -> targets.put(thread, cp));
        }
        return targets;
    }

    /**
     * 运行（或恢复/跳过）单个专家子图：
     * 已有 EXPERT_DONE 标记 → 直接复用汇报；有检查点无标记 → 中断续跑（注入审批结论）；
     * 无检查点 → 全新执行。子图 END 后写 EXPERT_DONE 标记（含汇报，恢复依据）。
     */
    private TeamBatch.Result runExpertSubgraph(AgentGraphContext ctx, Map<?, ?> dispatch,
                                        String threadKey, String approval, AgentGraphState outerState, TeamTask task,
                                        List<Map<String, Object>> completed) throws Exception {
        // 恢复分类
        var done = loadDoneReport(ctx, threadKey);
        if (done.isPresent()) {
            log.info("专家已完成（标记复用）threadKey={}", threadKey);
            return new TeamBatch.Result(done.get(), null);
        }

        // 跨运行只接受服务端核对过的终态报告。新运行自己的完成标记继续用于审批续跑，不能继承原审批。
        if (dispatch.get(TeamRecovery.ORIGINAL) instanceof Map<?, ?> original) {
            var report = new LinkedHashMap<String, Object>();
            original.forEach((key, value) -> report.put(key.toString(), value));
            boolean delivered = Boolean.TRUE.equals(report.get("delivered"));
            ctx.subSaver(threadKey).markDone(threadKey, report);
            ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_REPORT, delivered ? "沿用原交付" : "未选中恢复",
                    task.stamp(Map.of("seq", ctx.nextSeq(), "status", delivered ? "SUCCESS" : "SKIPPED",
                            "delivered", delivered, "reused", delivered)));
            return new TeamBatch.Result(report, null);
        }

        // 构建子图
        var handoff = ctx.structuredTeam() ? new TeamHandoff(ctx, outerState, asLong(dispatch.get("agentId")),
                task.round(), dispatch, completed) : null;
        StateGraph<AgentGraphState> subGraph = buildExpertSubgraph(ctx, threadKey, task, handoff);
        MysqlCheckpointSaver saver = ctx.subSaver(threadKey);
        int maxSteps = asInt(dispatch.get("maxSteps"), 8);
        CompiledGraph<AgentGraphState> app = subGraph.compile(CompileConfig.builder()
                .checkpointSaver(saver)
                .recursionLimit(maxSteps * 3)
                .releaseThread(false)
                .build());
        RunnableConfig config = RunnableConfig.builder().threadId(threadKey).build();

        Map<String, Object> report = buildReportSkeleton(dispatch);
        boolean reachedEnd = false;
        String finalAnswer = null;
        try {
            GraphInput input;
            var checkpoint = saver.get(config);
            if (checkpoint.isEmpty()) {
                input = GraphInput.args(subInitialState(outerState, dispatch));
            } else if (ctx.getApprovalToolJournal() == null) {
                // 刚解除依赖的成员只有入口检查点，不能继承上游的通过或驳回。
                input = GraphInput.resume(NODE_EXPERT_APPROVAL.equals(checkpoint.get().getNextNodeId())
                        && ("APPROVED".equals(approval) || "REJECTED".equals(approval))
                        ? Map.of(AgentGraphState.EXPERT_APPROVAL, approval) : Map.of());
            } else {
                var targets = outerState.<Map<?, ?>>value(AgentGraphState.APPROVED_EXPERT_CHECKPOINTS).orElse(Map.of());
                if (NODE_EXPERT_APPROVAL.equals(checkpoint.get().getNextNodeId())
                        && checkpoint.get().getId().equals(targets.get(threadKey))
                        && ("APPROVED".equals(approval) || "REJECTED".equals(approval))) {
                    app.updateState(config, Map.of(AgentGraphState.EXPERT_APPROVAL, approval));
                }
                input = GraphInput.resume();
            }
            var iterator = app.stream(input, config).iterator();
            while (true) {
                ctx.remainingBudget();
                if (!iterator.hasNext()) break;
                var out = iterator.next();
                if (out.isEND()) {
                    reachedEnd = true;
                    finalAnswer = out.state().value(SUB_REPORT).map(String::valueOf).orElse(null);
                    KnowledgeHistory.attach(report, out.state(), asLong(dispatch.get("agentId")));
                    if (handoff != null) {
                        TeamHandoff.finish(report, out.state(), finalAnswer);
                        if (outerState.<Boolean>value(TeamRecovery.ELIGIBLE).orElse(false)) {
                            TeamRecovery.incomplete(report, dispatch, out.state());
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            org.bsc.langgraph4j.GraphInterruptException interrupt = findInterrupt(e);
            if (interrupt != null) {
                // 中断：已完成的其他子运行照常落标记，本专家恢复时从此处续跑
                return new TeamBatch.Result(null, "[" + report.get("agent") + "] " + interrupt.getMessage());
            }
            throw e;
        }
        ctx.remainingBudget();
        if (!reachedEnd) {
            // 框架吞掉中断异常正常收流（动态中断）：本专家待审批，不写完成标记
            String reason = saver.lastInterruptReason(config)
                    .orElseGet(() -> "工具调用需要人工确认（明细见决策步骤）");
            return new TeamBatch.Result(null, "[" + report.get("agent") + "] " + reason);
        }
        if (finalAnswer == null) {
            finalAnswer = "（专家未产出结论）";
        }
        report.put("output", finalAnswer);
        saver.markDone(threadKey, report);
        var payload = task.stamp(Map.of(
                "seq", ctx.nextSeq(), "status", "SUCCESS",
                "output", decisionJsonParser.truncate(finalAnswer),
                "agentCode", report.get("agentCode")));
        if (handoff != null) payload.put("delivered", report.get("delivered"));
        ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_REPORT, "[" + report.get("agent") + "] 汇报", payload);
        return new TeamBatch.Result(report, null);
    }

    /** 单专家子图：decide →（approval→）tools 循环 → report */
    private StateGraph<AgentGraphState> buildExpertSubgraph(AgentGraphContext ctx, String threadKey, TeamTask task,
                                                          TeamHandoff handoff)
            throws org.bsc.langgraph4j.GraphStateException {
        return new StateGraph<>(AgentGraphState::new)
                .addNode(NODE_EXPERT_DECIDE, expertDecideNode(ctx, task, handoff))
                .addNode(NODE_EXPERT_APPROVAL,
                        org.bsc.langgraph4j.action.AsyncNodeActionWithConfig.node_async(expertApprovalNode(ctx, task)))
                .addNode(NODE_EXPERT_TOOLS, expertToolsNode(ctx, threadKey, task, handoff))
                .addNode(NODE_EXPERT_REPORT, expertReportNode(ctx))
                .addEdge(StateGraph.START, NODE_EXPERT_DECIDE)
                .addConditionalEdges(NODE_EXPERT_DECIDE, AsyncEdgeAction.edge_async(state -> {
                    Map<?, ?> decision = state.value(AgentGraphState.DECISION)
                            .map(v -> (Map<?, ?>) v).orElse(Map.of());
                    int expertSteps = state.value(AgentGraphState.EXPERT_STEPS).map(v -> (Integer) v).orElse(0);
                    int limit = state.value(SUB_DISPATCH)
                            .map(v -> (Map<?, ?>) v).map(d -> asInt(d.get("maxSteps"), 8))
                            .orElse(8);
                    boolean approved = "APPROVED".equals(state.value(AgentGraphState.EXPERT_APPROVAL)
                            .map(String::valueOf).orElse(""));
                    if (!"tool".equals(decision.get("action")) || expertSteps > limit
                            || !(decision.get("calls") instanceof List<?> calls) || calls.isEmpty()) {
                        return "done";
                    }
                    // 同一个工具在不同专家上可以有不同审批要求，禁止使用团队的全局工具声明替代。
                    var dispatch = state.<Map<?, ?>>value(SUB_DISPATCH).orElse(Map.of());
                    var registry = ctx.toolsFor(asLong(dispatch.get("agentId")));
                    var allowed = allowedToolsOf(ctx, state);
                    List<String> toolNames = calls.stream()
                            .map(c -> String.valueOf(((Map<?, ?>) c).get("tool")))
                            .filter(name -> registry.isAllowed(name, allowed))
                            .toList();
                    return !approved && registry.requiresApproval(toolNames) ? "approval" : "tools";
                }), Map.of("tools", NODE_EXPERT_TOOLS, "approval", NODE_EXPERT_APPROVAL, "done", NODE_EXPERT_REPORT))
                .addConditionalEdges(NODE_EXPERT_APPROVAL, AsyncEdgeAction.edge_async(state ->
                        "REJECTED".equals(state.value(AgentGraphState.EXPERT_APPROVAL)
                                .map(String::valueOf).orElse(""))
                                ? "rejected" : "approved"), Map.of(
                        "approved", NODE_EXPERT_TOOLS,
                        "rejected", NODE_EXPERT_REPORT))
                .addEdge(NODE_EXPERT_TOOLS, NODE_EXPERT_DECIDE)
                .addEdge(NODE_EXPERT_REPORT, StateGraph.END);
    }

    /** 分工模式的子图只保留当前任务和自己的工具历史，上游结论从父图按需核验，不复制整段会话。 */
    private Map<String, Object> subInitialState(AgentGraphState outerState, Map<?, ?> dispatch) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put(SUB_DISPATCH, new LinkedHashMap<>((Map<String, ?>) dispatch));
        if (!dispatch.containsKey("deliverable")) {
            state.put(AgentGraphState.INPUT, outerState.value(AgentGraphState.INPUT).map(String::valueOf).orElse(""));
            state.put(AgentGraphState.IMAGE_TEXT, outerState.value(AgentGraphState.IMAGE_TEXT).map(String::valueOf).orElse(""));
            state.put(AgentGraphState.CONVERSATION_MEMORY, outerState.value(AgentGraphState.CONVERSATION_MEMORY)
                    .map(String::valueOf).orElse(""));
        }
        var history = new ArrayList<Map<String, Object>>();
        if (dispatch.get(TeamRecovery.DOCUMENTS) instanceof List<?> documents) {
            for (var result : documents) {
                history.add(Map.of("tool", DocumentSearchTool.CODE, "result", result, "status", "SUCCESS"));
            }
        }
        state.put(AgentGraphState.TOOL_HISTORY, history);
        state.put(AgentGraphState.EXPERT_STEPS, 0);
        state.put(AgentGraphState.EXPERT_APPROVAL, "");
        return state;
    }

    // ========== 专家决策节点（子图内） ==========

    private AsyncNodeAction<AgentGraphState> expertDecideNode(AgentGraphContext ctx, TeamTask task, TeamHandoff handoff) {
        return AsyncNodeAction.node_async(state -> {
            Map<?, ?> dispatch = state.value(SUB_DISPATCH)
                    .map(v -> (Map<?, ?>) v).orElse(Map.of());
            String agentCode = str(dispatch, "agentCode");
            String agentName = str(dispatch, "agentName", agentCode);
            List<String> allowedTools = allowedToolsOf(ctx, state);
            int limit = asInt(dispatch.get("maxSteps"), 8);
            int expertSteps = state.value(AgentGraphState.EXPERT_STEPS).map(v -> (Integer) v).orElse(0);

            // agentId 容错：存量检查点经全局 ObjectMapper LongSerializer 往返后为字符串形态
            AiAgentConfig agent = ctx.getRunCache().agent(asLong(dispatch.get("agentId")));
            // 降级路径：专家不可用或达步数上限，不调用模型直接产出汇报性结论
            String degraded = degradedReason(ctx, agent, limit, expertSteps);
            if (degraded == null && handoff != null && !handoff.receive(task, expertSteps == 0)) {
                // 仍走子图正常终点，产生可恢复的完成标记。其他成员提审时不会重新分派本项。
                return Map.of(AgentGraphState.DECISION, finalDecision("前置交付缺失或接收权限已变更，本项未执行"),
                        TeamRecovery.BLOCKED, expertSteps == 0 && handoff.waitingForDelivery(),
                        AgentGraphState.EXPERT_STEPS, expertSteps + 1);
            }
            if (degraded != null) {
                ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_DECIDE, "[" + agentName + "] 决策", task.stamp(Map.of(
                        "seq", ctx.nextSeq(), "status", "SKIPPED", "output", degraded,
                        "agentCode", agentCode)));
                return Map.of(
                        AgentGraphState.DECISION, finalDecision(degraded),
                        AgentGraphState.EXPERT_STEPS, expertSteps + 1);
            }

            boolean finishing = dispatch.containsKey(TeamRecovery.DOCUMENTS);
            Map<String, Object> decision;
            try {
                decision = decideExpert(ctx, state, agent, dispatch, finishing ? List.of() : allowedTools, expertSteps, task, handoff);
            } catch (RuntimeException failure) {
                if (handoff == null) throw failure;
                throw new TeamRecovery.DecisionFailure(state, failure);
            }
            if (finishing && !"final".equals(decision.get("action"))) {
                throw new BusinessException(403, "仅可根据原检索结果完成交付");
            }
            if (handoff != null && "final".equals(decision.get("action"))) decision.put(SUB_DELIVERED, true);
            ChatResponse last = (ChatResponse) decision.remove("__response");
            String raw = String.valueOf(decision.remove("__raw"));
            ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_DECIDE, "[" + agentName + "] 决策", task.stamp(Map.of(
                    "seq", ((Number) decision.remove("__seq")).intValue(), "status", "SUCCESS",
                    "output", decisionJsonParser.truncate(raw),
                    "tokensIn", last != null ? nullToZero(last.getInputTokens()) : 0,
                    "tokensOut", last != null ? nullToZero(last.getOutputTokens()) : 0,
                    "durationMs", decision.remove("__durationMs"),
                    "modelId", decision.remove("__modelId"),
                    "agentCode", agentCode)));
            return Map.of(
                    AgentGraphState.DECISION, decision,
                    AgentGraphState.EXPERT_STEPS, expertSteps + 1);
        });
    }

    /** 降级原因（专家不可用 / 决策模型未绑定 / 达步数上限），可执行返回 null */
    private String degradedReason(AgentGraphContext ctx, AiAgentConfig agent, int limit, int expertSteps) {
        if (agent == null || agent.getStatus() == null || agent.getStatus() != 1) {
            return "（专家不可用：配置缺失或未启用）";
        }
        if (resolveDecisionModel(ctx, agent) == null) {
            return "（专家不可用：决策模型未绑定，需在其 Agent 配置 model_bindings.decision）";
        }
        if (expertSteps > limit) {
            return "（达到该专家步数上限，提前结束）";
        }
        return null;
    }

    /** 检查点往返数值容错：兼容存量字符串形态（全局 ObjectMapper LongSerializer 曾把 Long 写成字符串） */
    static Long asLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s && s.matches("-?\\d+")) {
            return Long.valueOf(s);
        }
        return null;
    }

    static int asInt(Object value, int defaultValue) {
        Long parsed = asLong(value);
        return parsed == null ? defaultValue : parsed.intValue();
    }

    private Map<String, Object> decideExpert(AgentGraphContext ctx, AgentGraphState state, AiAgentConfig agent,
                                             Map<?, ?> dispatch, List<String> allowedTools, int expertSteps,
                                             TeamTask progress, TeamHandoff handoff) {
        String agentCode = str(dispatch, "agentCode");
        String agentName = str(dispatch, "agentName", agentCode);
        String task = str(dispatch, "task");
        AiModelConfig model = resolveDecisionModel(ctx, agent);
        int seq = ctx.nextSeq();
        ctx.emit(AgentEvents.Type.STEP_START, NODE_EXPERT_DECIDE, "[" + agentName + "] 决策", progress.stamp(Map.of(
                "seq", seq, "model", model.getModelName(), "step", expertSteps + 1,
                "agentCode", agentCode)));
        long start = System.currentTimeMillis();

        Consumer<String> onDelta = delta -> ctx.emit(AgentEvents.Type.THOUGHT, NODE_EXPERT_DECIDE,
                "[" + agentName + "] 决策", Map.of("delta", delta));
        Consumer<String> onReasoning = reasoning -> ctx.emit(AgentEvents.Type.REASONING, NODE_EXPERT_DECIDE,
                "[" + agentName + "] 思考", Map.of("delta", reasoning));
        ChatResponse response = null;
        if (nativeToolCalling.enabled(model)) {
            ctx.checkModelAccess();
            try {
                response = nativeToolCalling.call(ctx.budgeted(buildExpertNativePrompt(ctx, state, agent, task, allowedTools, handoff), agent.getId()),
                        model, ctx.toolsFor(agent.getId()), allowedTools, onDelta, ctx.remainingBudget());
            } catch (BusinessException denied) {
                throw denied;
            } catch (NativeToolCalling.ToolsUnsupportedException e) {
                log.info("[team-expert] native 不支持，回退 JSON 协议: {}", e.getMessage());
            } catch (Exception e) {
                log.warn("[team-expert] native 调用失败，回退 JSON 协议: {}", e.getMessage());
            }
        }
        if (response == null) {
            ChatRequest request = new ChatRequest();
            request.setContent(buildExpertPrompt(ctx, state, agent, task, allowedTools, handoff));
            request.setTemperature(0.1);
            ctx.checkModelAccess();
            response = llmClient.chatForDecision(ctx.budgeted(request, agent.getId()), model, onDelta, onReasoning);
        }
        if (!Boolean.TRUE.equals(response.getSuccess())) {
            throw new BusinessException("专家决策模型调用失败 [" + agentName + "]: " + response.getErrorMessage());
        }
        Map<String, Object> decision = decisionJsonParser.parseDecision(response.getContent());
        if (decision == null) {
            ChatRequest retryRequest = new ChatRequest();
            retryRequest.setContent(buildExpertPrompt(ctx, state, agent, task, allowedTools, handoff)
                    + "\n\n注意：上一次输出无法解析为合法 JSON，请务必只输出一个完整合法的 JSON 对象。");
            retryRequest.setTemperature(0.1);
            ctx.checkModelAccess();
            ChatResponse retryResponse = llmClient.chatForDecision(ctx.budgeted(retryRequest, agent.getId()), model, onDelta, onReasoning);
            if (Boolean.TRUE.equals(retryResponse.getSuccess())) {
                Map<String, Object> retryDecision = decisionJsonParser.parseDecision(retryResponse.getContent());
                if (retryDecision != null) {
                    return decorate(retryDecision, retryResponse, seq, System.currentTimeMillis() - start, model);
                }
            }
            if (handoff != null) throw new BusinessException("成员未返回有效的交付结论");
            if (response.getContent() == null || response.getContent().isBlank()) {
                throw new BusinessException("专家决策模型返回空内容 [" + agentName + "]，请重试");
            }
            decision = new LinkedHashMap<>();
            decision.put("action", "final");
            decision.put("answer", response.getContent());
        }
        return decorate(decision, response, seq, System.currentTimeMillis() - start, model);
    }

    private Map<String, Object> decorate(Map<String, Object> decision, ChatResponse response,
                                         int seq, long durationMs, AiModelConfig model) {
        decision.put("__response", response);
        decision.put("__raw", response.getContent());
        decision.put("__seq", seq);
        decision.put("__durationMs", durationMs);
        decision.put("__modelId", response.getModelId() == null ? model.getId() : response.getModelId());
        return decision;
    }

    private Map<String, Object> finalDecision(String answer) {
        Map<String, Object> decision = new LinkedHashMap<>();
        decision.put("action", "final");
        decision.put("answer", answer);
        return decision;
    }

    private String buildExpertPrompt(AgentGraphContext ctx, AgentGraphState state, AiAgentConfig agent,
                                     String task, List<String> allowedTools, TeamHandoff handoff) {
        StringBuilder sb = new StringBuilder();
        sb.append(agent.getSystemPrompt()).append('\n');
        sb.append(ctx.getTeamSkillPrompts().getOrDefault(agent.getId(), ""));
        var registry = ctx.toolsFor(agent.getId());
        sb.append("可用工具：\n").append(registry.describeTools(allowedTools)).append('\n');
        String tables = registry.isAllowed("sql_query", allowedTools) ? promptBudgeter.renderTables(task,
                tableSchemaInspector.enabledTables(), tableColumnSchemaCache::columnsOf) : "";
        if (!tables.isBlank()) {
            sb.append("数据库可用表（编写 SQL 必须使用以下真实表名与列名，禁止臆造）：\n").append(tables).append('\n');
        }
        String userTemplate = agent.getUserPromptTemplate();
        sb.append(userTemplate == null || userTemplate.isBlank() ? task
                : userTemplate.replace("{input}", task)).append('\n');
        appendSharedContext(ctx, state, sb, agent.getId(), handoff);
        String history = promptBudgeter.renderToolHistory(
                KnowledgeHistory.read(state, ctx.toolsFor(agent.getId())).records(), null);
        if (!history.isBlank()) {
            sb.append("已执行的工具与结果：\n").append(history);
        }
        sb.append("""

                请以严格 JSON 输出决策（不要包含其他文字、不要用 markdown 代码块包裹）：
                1. 需要调用工具：{"action":"tool","calls":[{"tool":"工具名","args":{参数}}],"thought":"原因"}
                2. 可以回答：{"action":"final","answer":"完整回答"}
                """);
        return sb.toString();
    }

    /** native 轨专家提示词（无 JSON 协议说明，tools 结构化传递） */
    private ChatRequest buildExpertNativePrompt(AgentGraphContext ctx, AgentGraphState state, AiAgentConfig agent,
                                                String task, List<String> allowedTools, TeamHandoff handoff) {
        StringBuilder sb = new StringBuilder();
        sb.append(agent.getSystemPrompt()).append('\n');
        sb.append(ctx.getTeamSkillPrompts().getOrDefault(agent.getId(), ""));
        String tables = ctx.toolsFor(agent.getId()).isAllowed("sql_query", allowedTools) ? promptBudgeter.renderTables(task, tableSchemaInspector.enabledTables(),
                tableColumnSchemaCache::columnsOf) : "";
        if (!tables.isBlank()) {
            sb.append("数据库可用表（编写 SQL 必须使用以下真实表名与列名，禁止臆造）：\n").append(tables).append('\n');
        }
        String userTemplate = agent.getUserPromptTemplate();
        sb.append(userTemplate == null || userTemplate.isBlank() ? task
                : userTemplate.replace("{input}", task)).append('\n');
        appendSharedContext(ctx, state, sb, agent.getId(), handoff);
        String history = promptBudgeter.renderToolHistory(
                KnowledgeHistory.read(state, ctx.toolsFor(agent.getId())).records(), null);
        if (!history.isBlank()) {
            sb.append("已执行的工具与结果：\n").append(history);
        }
        sb.append("\n请决定：需要工具则调用对应工具（仅限分派允许的工具）；已可回答则直接给出完整回答。");
        ChatRequest request = new ChatRequest();
        request.setContent(sb.toString());
        request.setTemperature(0.1);
        return request;
    }

    /** 原生调用、JSON 协议和格式重试都使用当前成员的职责和授权输入。 */
    private void appendSharedContext(AgentGraphContext ctx, AgentGraphState state, StringBuilder sb, long agentId,
                                     TeamHandoff handoff) {
        if (handoff != null) {
            var dispatch = state.<Map<?, ?>>value(SUB_DISPATCH).orElseThrow();
            if (dispatch.containsKey(TeamRecovery.DOCUMENTS)) {
                AgentApprovalQueue.withTenant(ctx.getTenantId(), () -> {
                    TeamRecovery.verifyDocuments(ctx, dispatch);
                    return null;
                });
                sb.append("检索已完成，根据已有证据直接回答，禁止再次请求工具。\n");
            }
            ctx.getTeamMembers().stream().filter(member -> member.getAgentId() == agentId).findFirst()
                    .ifPresent(member -> sb.append("本成员职责：").append(member.getMemberRole()).append('\n'));
            sb.append(handoff.prompt());
            return;
        }
        state.value(AgentGraphState.IMAGE_TEXT)
                .map(String::valueOf).filter(t -> !t.isBlank())
                .ifPresent(t -> sb.append("图片识别结果：").append(t).append('\n'));
        String memory = state.value(AgentGraphState.CONVERSATION_MEMORY)
                .map(String::valueOf).orElse("");
        String rendered = promptBudgeter.renderMemory(memory);
        if (!rendered.isBlank()) {
            sb.append("先前对话结论（同会话历史，供参考，勿重复执行已完成的查询）：\n")
                    .append(rendered).append('\n');
        }
    }

    /**
     * 解析成员 Agent 的决策模型绑定：{"decision":{"modelId":..}|{"modelType":"text"}}（经 run 级缓存）
     */
    private AiModelConfig resolveDecisionModel(AgentGraphContext ctx, AiAgentConfig agent) {
        try {
            if (agent.getModelBindings() == null || agent.getModelBindings().isBlank()) {
                return null;
            }
            JsonNode binding = objectMapper.readTree(agent.getModelBindings()).path("decision");
            RunScopedCache runCache = ctx.getRunCache();
            if (binding.has("modelId")) {
                return runCache.model(binding.get("modelId").asLong());
            }
            if (binding.has("modelType")) {
                return runCache.modelByType(binding.get("modelType").asText());
            }
        } catch (Exception e) {
            log.warn("解析专家模型绑定失败 agentId={}: {}", agent.getId(), e.getMessage());
        }
        return null;
    }

    // ========== 专家审批节点（子图内，按策略中断） ==========

    private org.bsc.langgraph4j.action.NodeActionWithConfig<AgentGraphState> expertApprovalNode(AgentGraphContext ctx,
                                                                                              TeamTask task) {
        return (state, config) -> {
            String approval = state.value(AgentGraphState.EXPERT_APPROVAL)
                    .map(String::valueOf).orElse("");
            if (!"APPROVED".equals(approval) && !"REJECTED".equals(approval)) {
                var dispatch = state.<Map<?, ?>>value(SUB_DISPATCH).orElse(Map.of());
                String detail = GraphSupport.describePendingCalls(state, objectMapper, ctx.toolsFor(asLong(dispatch.get("agentId"))));
                String agentName = task.agentName();
                ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_APPROVAL, "[" + agentName + "] 人工确认", task.stamp(Map.of(
                        "seq", ctx.nextSeq(), "status", "INTERRUPTED",
                        "output", "工具调用等待人工确认：" + detail)));
                throw new org.bsc.langgraph4j.GraphInterruptException(config,
                        "专家 [" + agentName + "] 的工具调用需要人工确认：\n" + detail);
            }
            // 仅当该专家的检查点实际接收了决定才记录。单列恢复步骤，避免任务中心将它记为又一次中断。
            ctx.emit(AgentEvents.Type.STEP_END, EVENT_EXPERT_RESUME, "审批结果", task.stamp(Map.of(
                    "seq", ctx.nextSeq(), "status", "SUCCESS", "approval", approval)));
            return Map.of();
        };
    }

    // ========== 专家工具执行节点（子图内，白名单校验 + 并行执行） ==========

    private AsyncNodeAction<AgentGraphState> expertToolsNode(AgentGraphContext ctx, String threadKey, TeamTask task,
                                                            TeamHandoff handoff) {
        return AsyncNodeAction.node_async(state -> {
            if (handoff != null) handoff.requireReadable();
            Map<?, ?> decision = state.value(AgentGraphState.DECISION)
                    .map(v -> (Map<?, ?>) v).orElse(Map.of());
            Map<?, ?> dispatch = state.value(SUB_DISPATCH)
                    .map(v -> (Map<?, ?>) v).orElse(Map.of());
            String agentCode = str(dispatch, "agentCode");
            String agentName = str(dispatch, "agentName", agentCode);
            List<String> allowedTools = allowedToolsOf(ctx, state);
            List<?> calls = (List<?>) decision.get("calls");
            List<Map<String, Object>> history = state.value(AgentGraphState.TOOL_HISTORY)
                    .map(v -> (List<Map<String, Object>>) v).orElse(new ArrayList<>());
            if (calls == null || calls.isEmpty()) {
                return Map.of();
            }
            long start = System.currentTimeMillis();
            var invocation = new ToolParallelExecutor.Invocation(threadKey,
                    state.<Integer>value(AgentGraphState.EXPERT_STEPS).orElse(0), allowedTools, asLong(dispatch.get("agentId")),
                    "APPROVED".equals(state.value(AgentGraphState.EXPERT_APPROVAL).orElse("")), task);
            var newHistory = toolParallelExecutor.runParallel(ctx, NODE_EXPERT_TOOLS, calls, ctx.toolContext(), agentCode,
                    agentName, ctx::nextSeq, decisionJsonParser::truncate, EXPERT_TOOL_WAIT_MINUTES, invocation);
            history.addAll(newHistory);
            ctx.emit(AgentEvents.Type.STEP_END, NODE_EXPERT_TOOLS, "[" + agentName + "] 工具执行", task.stamp(Map.of(
                    "seq", ctx.nextSeq(), "status", "SUCCESS",
                    "calls", newHistory.size(), "durationMs", System.currentTimeMillis() - start,
                    "agentCode", agentCode)));
            return Map.of(AgentGraphState.TOOL_HISTORY, history, AgentGraphState.EXPERT_APPROVAL, "");
        });
    }

    // ========== 专家汇报节点（子图内，产出 SUB_REPORT） ==========

    private AsyncNodeAction<AgentGraphState> expertReportNode(AgentGraphContext ctx) {
        return AsyncNodeAction.node_async(state -> {
            Map<?, ?> dispatch = state.value(SUB_DISPATCH)
                    .map(v -> (Map<?, ?>) v).orElse(Map.of());
            String approval = state.value(AgentGraphState.EXPERT_APPROVAL)
                    .map(String::valueOf).orElse("");
            String output;
            if ("REJECTED".equals(approval)) {
                output = "本轮工具调用已被人工审核驳回，未执行。";
            } else {
                Map<?, ?> decision = state.value(AgentGraphState.DECISION)
                        .map(v -> (Map<?, ?>) v).orElse(Map.of());
                output = "final".equals(String.valueOf(decision.get("action")))
                        ? String.valueOf(decision.get("answer")) : "（专家提前结束，未产出结论）";
            }
            if (!"REJECTED".equals(approval)) {
                output = KnowledgeHistory.read(state, ctx.toolsFor(asLong(dispatch.get("agentId")))).answer(output);
            }
            var decision = state.<Map<?, ?>>value(AgentGraphState.DECISION).orElse(Map.of());
            return Map.of(SUB_REPORT, output,
                    SUB_DELIVERED, !"REJECTED".equals(approval) && Boolean.TRUE.equals(decision.get(SUB_DELIVERED)),
                    AgentGraphState.EXPERT_APPROVAL, "");
        });
    }

    // ========== 总结节点（Supervisor 直出 或 流式总结） ==========

    private AsyncNodeAction<AgentGraphState> summaryNode(AgentGraphContext ctx) {
        return AsyncNodeAction.node_async(state -> {
            String supervisorAnswer = state.value(AgentGraphState.SUPERVISOR_ANSWER)
                    .map(String::valueOf).orElse("");
            var knowledge = KnowledgeHistory.reports(state, ctx);
            if (!supervisorAnswer.isBlank()) {
                supervisorAnswer = knowledge.answer(supervisorAnswer);
                ctx.emit(AgentEvents.Type.CONTENT, NODE_SUMMARY, "总结回答", Map.of("delta", supervisorAnswer));
                ctx.emit(AgentEvents.Type.STEP_END, NODE_SUMMARY, "总结回答", Map.of(
                        "seq", ctx.nextSeq(), "status", "SUCCESS",
                        "output", decisionJsonParser.truncate(supervisorAnswer)));
                return Map.of(AgentGraphState.FINAL_ANSWER, supervisorAnswer);
            }
            var synthesis = ctx.structuredTeam() && hasReports(state)
                    ? new TeamSummary(ctx, state, knowledge, promptBudgeter) : null;
            // 没有可读交付时由服务端交代缺口，避免让总结模型猜测或产生无用的调用。
            if (synthesis != null && synthesis.empty()) {
                var result = synthesis.finish("");
                var payload = new LinkedHashMap<String, Object>();
                payload.put("seq", ctx.nextSeq());
                payload.put("status", "SUCCESS");
                payload.put("output", decisionJsonParser.truncate(result.answer()));
                result.attach(payload);
                TeamRecovery.attach(payload, ctx, state, false);
                ctx.emit(AgentEvents.Type.CONTENT, NODE_SUMMARY, "总结回答", Map.of("delta", result.answer()));
                ctx.emit(AgentEvents.Type.STEP_END, NODE_SUMMARY, "总结回答", payload);
                return Map.of(AgentGraphState.FINAL_ANSWER, result.answer());
            }
            AiModelConfig model = ctx.getNodeModels().get(KEY_SUMMARY);
            if (model == null) {
                model = ctx.getNodeModels().get(KEY_SUPERVISOR);
            }
            if (model == null) {
                throw new BusinessException("总结节点未绑定模型（团队 model_bindings.summary）");
            }
            int seq = ctx.nextSeq();
            long start = System.currentTimeMillis();
            ctx.emit(AgentEvents.Type.STEP_START, NODE_SUMMARY, "总结回答", Map.of(
                    "seq", seq, "model", model.getModelName()));
            StringBuilder sb = new StringBuilder();
            if (ctx.structuredTeam()) {
                sb.append(ctx.getAgentConfig().getSystemPrompt()).append('\n');
                state.<String>value(AgentGraphState.IMAGE_TEXT).filter(t -> !t.isBlank())
                        .ifPresent(t -> sb.append("图片识别结果：").append(t).append('\n'));
                String memory = promptBudgeter.renderMemory(state.<String>value(AgentGraphState.CONVERSATION_MEMORY).orElse(""));
                if (!memory.isBlank()) sb.append("先前对话结论（同会话历史，供参考）：\n").append(memory).append('\n');
            }
            sb.append(ctx.getTeamSkillPrompts().getOrDefault(0L, ""));
            sb.append("用户任务：").append(state.value(AgentGraphState.INPUT)
                    .map(String::valueOf).orElse("")).append('\n');
            sb.append("各专家工作汇报：\n");
            if (synthesis == null) {
                sb.append(promptBudgeter.renderReports(knowledge.records())).append("请综合以上专家汇报，给出完整、准确的最终回答。");
            } else {
                sb.append(synthesis.prompt());
            }

            // 结构化总结可能分段返回 JSON。重发前和最终推送前都复核，任何未校验片段均不能先进入对话。
            Runnable recheck = () -> {
                if (synthesis != null && !knowledge.equals(KnowledgeHistory.reports(state, ctx))) {
                    throw new BusinessException(403, "交付来源已变更，请重新发起运行");
                }
            };
            GraphSupport.Summary summary;
            try {
                summary = GraphSupport.summarize(ctx, llmClient, model, sb.toString(), summaryTimeoutMs(), delta -> {
                    if (synthesis == null && !knowledge.searched()) {
                        ctx.emit(AgentEvents.Type.CONTENT, NODE_SUMMARY, "总结回答", Map.of("delta", delta));
                    }
                }, recheck);
            } catch (RuntimeException failure) {
                if (synthesis != null) {
                    // 总结模型失败时，保留可再次核验的分派清单，不把异常正文或未完成的回答写入索引。
                    var interrupted = new LinkedHashMap<String, Object>();
                    interrupted.put("seq", seq);
                    interrupted.put("status", "FAILED");
                    TeamRecovery.attach(interrupted, ctx, state, true);
                    ctx.emit(AgentEvents.Type.STEP_END, NODE_SUMMARY, "总结回答", interrupted);
                }
                throw failure;
            }
            String answer = summary.answer();
            var payload = new LinkedHashMap<String, Object>();
            payload.putAll(Map.of("seq", seq, "durationMs", System.currentTimeMillis() - start,
                    "tokensIn", summary.tokensIn(), "tokensOut", summary.tokensOut(), "modelId", model.getId()));
            if (synthesis != null) {
                try {
                    ctx.checkModelAccess();
                    recheck.run();
                } catch (BusinessException denied) {
                    // 模型已返回用量。来源在生成中失效时需记账并结束进度，但不能归档或推送被撤权的回答。
                    payload.put("status", "FAILED");
                    ctx.emit(AgentEvents.Type.STEP_END, NODE_SUMMARY, "总结回答", payload);
                    throw denied;
                }
                var result = synthesis.finish(answer);
                answer = result.answer();
                result.attach(payload);
                TeamRecovery.attach(payload, ctx, state, false);
            } else if (knowledge.searched()) {
                answer = KnowledgeHistory.reports(state, ctx).answer(answer);
            }
            if (synthesis != null || knowledge.searched()) {
                ctx.emit(AgentEvents.Type.CONTENT, NODE_SUMMARY, "总结回答", Map.of("delta", answer));
            }
            payload.put("status", "SUCCESS");
            payload.put("output", decisionJsonParser.truncate(answer));
            ctx.emit(AgentEvents.Type.STEP_END, NODE_SUMMARY, "总结回答", payload);
            return Map.of(AgentGraphState.FINAL_ANSWER, answer);
        });
    }

    // ========== 辅助 ==========

    /** 恢复时取分派快照与当前策略的交集，旧检查点的空列表仍表示继承。 */
    private List<String> allowedToolsOf(AgentGraphContext ctx, AgentGraphState state) {
        Map<?, ?> dispatch = state.<Map<?, ?>>value(SUB_DISPATCH).orElse(Map.of());
        Object raw = dispatch.get("allowedTools");
        if (!(raw instanceof List<?> snapshot) || snapshot.stream().anyMatch(code -> !(code instanceof String))) {
            throw new BusinessException("专家工具分派无效");
        }
        var entry = memberIndex(ctx).get(str(dispatch, "agentCode"));
        if (entry == null || !Objects.equals(entry.member().getAgentId(), asLong(dispatch.get("agentId")))
                || TeamToolMode.NONE.name().equals(dispatch.get("toolMode"))) {
            return List.of();
        }
        List<String> current = entry.policy().filter();
        if (snapshot.isEmpty()) {
            // 只有旧快照或明确的继承模式允许空名单继承。
            return dispatch.get("toolMode") == null || TeamToolMode.INHERIT.name().equals(dispatch.get("toolMode"))
                    ? current : List.of();
        }
        return snapshot.stream().map(String.class::cast).filter(code -> current == null || current.contains(code)).toList();
    }

    private Map<String, Object> buildReportSkeleton(Map<?, ?> dispatch) {
        Map<String, Object> report = new LinkedHashMap<>();
        if (dispatch.containsKey("deliverable")) {
            for (var key : List.of("agentId", "round", "assignment", "deliverable")) report.put(key, dispatch.get(key));
            if (dispatch.containsKey(TeamBatch.DEPENDENCIES)) {
                report.put(TeamBatch.DEPENDENCIES, dispatch.get(TeamBatch.DEPENDENCIES));
            }
            report.put("delivered", false);
        }
        report.put("agent", str(dispatch, "agentName", str(dispatch, "agentCode")));
        report.put("agentCode", str(dispatch, "agentCode"));
        report.put("task", str(dispatch, "task"));
        report.put("output", "");
        return report;
    }

    private Map<String, Object> degradedReport(Map<?, ?> dispatch, String reason) {
        Map<String, Object> report = buildReportSkeleton(dispatch);
        report.put("output", reason);
        return report;
    }

    private java.util.Optional<Map<String, Object>> loadDoneReport(AgentGraphContext ctx, String threadKey) {
        try {
            return ctx.subSaver(threadKey).loadDone(threadKey)
                    .map(state -> {
                        Object report = state.get("report") == null ? state : state.get("report");
                        return report instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
                    });
        } catch (RuntimeException e) {
            if (ctx.structuredTeam() || ctx.getApprovalToolJournal() != null) throw e;
            return java.util.Optional.empty();
        }
    }

    private org.bsc.langgraph4j.GraphInterruptException findInterrupt(Throwable error) {
        Throwable cur = error;
        int depth = 0;
        while (cur != null && depth++ < 10) {
            if (cur instanceof org.bsc.langgraph4j.GraphInterruptException interrupt) {
                return interrupt;
            }
            cur = cur.getCause();
        }
        return null;
    }

    private long summaryTimeoutMs() {
        return GraphSupport.summaryTimeoutMs(aiModuleConfig.getClient().getSummaryTimeout());
    }

    private int nullToZero(Integer value) {
        return GraphSupport.nullToZero(value);
    }

    /** Map<?,?> 安全取字符串（getOrDefault 与通配符类型不兼容） */
    private String str(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private String str(Map<?, ?> map, String key, String defaultValue) {
        Object value = map.get(key);
        return value == null ? defaultValue : String.valueOf(value);
    }
}
