package com.forge.modules.ai.agent.graph;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.AgentEvents.TeamTask;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.TeamEvidence;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
import com.forge.modules.ai.agent.kernel.MysqlCheckpointSaver;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.dto.response.AgentChatSources.Assignment;
import com.forge.modules.ai.dto.response.AgentChatSources.Recovery;
import com.forge.modules.ai.entity.AiAgentCheckpoint;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import tools.jackson.core.JacksonException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.forge.modules.ai.agent.graph.SupervisorTeamGraph.asInt;
import static com.forge.modules.ai.agent.graph.SupervisorTeamGraph.asLong;

/**
 * 结构化对话的单次人工恢复。总结时只归档分派清单和完成标记指纹。
 * 确认时按本人、原运行、线程与指纹重建队列，绝不从回答、前端或待审批的子图还原任务。
 */
public final class TeamRecovery {
    /** 总结步骤的内部索引，不发给浏览器。 */
    public static final String INDEX = "teamRecovery";
    /** 只有可恢复的首次纯文本对话在父图持有此标志。 */
    public static final String ELIGIBLE = "recoveryEligible";
    /** 新运行和审批续跑使用相同的冻结队列，禁止再次询问主管如何分派。 */
    public static final String QUEUES = "recoveryQueues";
    static final String ORIGINAL = "priorReport";
    static final String DOCUMENTS = "priorDocuments";
    static final String BLOCKED = "blockedBeforeStart";
    private static final String RETRY = "retryDispatch";

    private TeamRecovery() {}

    /** 已有终态报告的分派不启动子图，也没有可批准的工具调用。 */
    public static boolean retained(Object dispatch) {
        return dispatch instanceof Map<?, ?> item && item.get(ORIGINAL) instanceof Map<?, ?>;
    }

    /** 原分派的位置、展示名、执行结果及完成标记指纹。两个标志均为假表示已经交付。 */
    public record Part(String ref, String name, boolean failed, boolean waiting, String hash) {
        Assignment label() { return new Assignment(ref, name); }
    }

    /** 只允许由服务端生成。绑定原题和成员版本，防止浏览器拼接另一轮的分派。 */
    public record Index(String question, String version, List<Part> parts) {
        /** 前端只收到可读位置，不返回指纹、任务、工具或检查点。 */
        public Recovery preview() {
            return new Recovery(parts.stream().filter(Part::failed).map(Part::label).toList(),
                    parts.stream().filter(Part::waiting).map(Part::label).toList(),
                    parts.stream().filter(item -> !item.failed() && !item.waiting()).map(Part::label).toList());
        }
    }

    /** 恢复所用的私有队列，仅在原题、版本和全部完成标记通过校验后交给图执行器。 */
    public record Plan(AiAgentRun original, String question, String version, List<List<Map<String, Object>>> queues) {}

    /** 只在决策调用内创建，外层仍检查原始异常链中的租约、持久化和结果不明错误。 */
    static final class DecisionFailure extends RuntimeException {
        private final AgentGraphState state;

        DecisionFailure(AgentGraphState state, Throwable failure) {
            super(failure);
            this.state = state;
        }
    }

    /** 成员决策阶段的异常与工具执行异常严格区分。已检索文档时只允许用原坐标收尾。 */
    static void failedDecision(Map<String, Object> report, Map<?, ?> dispatch, Throwable error) {
        for (int depth = 0; depth < 16 && error != null && !(error instanceof DecisionFailure); depth++) {
            error = error.getCause();
        }
        if (!(error instanceof DecisionFailure failure)) return;
        var state = failure.state;
        error = failure.getCause();
        String issue = AgentChatIssue.classify(error, false);
        if ("ACCESS_DENIED".equals(issue) || error instanceof BusinessException business
                && Integer.valueOf(429).equals(business.getCode())) return;
        var history = state.<List<Map<String, Object>>>value(AgentGraphState.TOOL_HISTORY).orElse(List.of());
        if (!history.isEmpty()) {
            if (!history.stream().allMatch(call -> DocumentSearchTool.CODE.equals(call.get("tool"))
                    && "SUCCESS".equals(call.get("status")) && call.get("result") instanceof String)) return;
            // 保留结构化检索坐标，不能复制工具参数或原文。恢复时禁止再调用任何工具。
            report.put(DOCUMENTS, history.stream().map(call -> call.get("result")).toList());
        }
        report.put(RETRY, dispatch);
    }

    /** 初次执行或审批换节点后先核验复用的整条证据链。实际交接、调用及总结仍各自实时复查。 */
    static void authorize(AgentGraphContext ctx, AgentGraphState state) {
        var batches = state.<List<List<Map<String, Object>>>>value(QUEUES).orElse(null);
        if (batches == null) return;
        ctx.checkModelAccess();
        ctx.computeAttachmentIfAbsent("recoveryVerified", () -> AgentApprovalQueue.withTenant(ctx.getTenantId(), () -> {
            var reports = new ArrayList<Map<?, ?>>();
            for (var batch : batches) {
                TeamBatch.verify(ctx.getTaskPlan(), batch);
                for (var dispatch : batch) {
                    if (dispatch.get(ORIGINAL) instanceof Map<?, ?> report) reports.add(report);
                    verifyDocuments(ctx, dispatch);
                }
            }
            var original = new AgentGraphState(Map.of(AgentGraphState.AGENT_REPORTS, reports));
            for (var report : reports) {
                if (Boolean.TRUE.equals(report.get("delivered")) && !TeamHandoff.validForSummary(ctx, original, report)) {
                    throw new BusinessException(403, "原交付权限已变更，无法恢复");
                }
            }
            return true;
        }));
    }

    /** 按原轮次恢复，保留原位置和依赖。最后一批结束直接进入总结，禁止主管重新调度。 */
    static Map<String, Object> dispatch(AgentGraphContext ctx, AgentGraphState state) {
        authorize(ctx, state);
        var batches = state.<List<List<Map<String, Object>>>>value(QUEUES).orElseThrow();
        int round = state.<Integer>value(AgentGraphState.EXPERT_ROUND).orElse(0) + 1;
        require(!batches.isEmpty() && batches.size() < ctx.getTeam().getMaxRounds());
        if (round > batches.size()) return Map.of(AgentGraphState.DECISION, Map.of("action", "final"),
                AgentGraphState.STEPS, round, AgentGraphState.SUPERVISOR_ANSWER, "");
        var batch = batches.get(round - 1);
        for (int i = 0; i < batch.size(); i++) {
            var item = batch.get(i);
            var task = new TeamTask(round, i + 1, String.valueOf(item.get("agentName")));
            var payload = task.stamp(Map.of("seq", ctx.nextSeq(), "status", "SUCCESS",
                    "deliverable", item.get("deliverable"), TeamBatch.DEPENDENCIES, item.get(TeamBatch.DEPENDENCIES)));
            ctx.emit(AgentEvents.Type.STEP_END, SupervisorTeamGraph.NODE_SUPERVISOR, "恢复分派", payload);
        }
        return Map.of(AgentGraphState.DECISION, Map.of("action", "dispatch"), AgentGraphState.STEPS, round,
                AgentGraphState.DISPATCH_QUEUE, batch, AgentGraphState.EXPERT_ROUND, round,
                AgentGraphState.EXPERT_APPROVAL, "");
    }

    /** 按当前成员授权逐条核验原文档坐标，不带入任何审批结论。 */
    static void verifyDocuments(AgentGraphContext ctx, Map<?, ?> dispatch) {
        if (!(dispatch.get(DOCUMENTS) instanceof List<?> records)) return;
        var registry = ctx.toolsFor(asLong(dispatch.get("agentId")));
        for (var ref : records) {
            if (!TeamEvidence.readable(registry, ctx.toolContext(), true, DocumentSearchTool.CODE, ref)) {
                throw new BusinessException(403, "原检索依据已失效");
            }
        }
    }

    /** 只有未启动的依赖项或所有本地只读查询均明确失败的分派可重做。混合成败不能整组重发。 */
    static void incomplete(Map<String, Object> report, Map<?, ?> dispatch, AgentGraphState state) {
        if (Boolean.TRUE.equals(report.get("delivered"))) return;
        var history = state.<List<Map<String, Object>>>value(AgentGraphState.TOOL_HISTORY).orElse(List.of());
        if (history.isEmpty() && state.<Boolean>value(BLOCKED).orElse(false)) {
            report.put(BLOCKED, true);
        } else if (history.isEmpty() || !state.<Boolean>value(SupervisorTeamGraph.SUB_DELIVERED).orElse(false)
                || !history.stream().allMatch(call -> "FAILED".equals(call.get("status"))
                && call.get("tool") instanceof String name && !TeamEvidence.external(name))) {
            return;
        }
        report.put(RETRY, dispatch);
    }

    /** 成功但有缺口，或成员交付后总结模型失败时，才能核对一份完整的分派清单。 */
    static void attach(Map<String, Object> payload, AgentGraphContext ctx, AgentGraphState state, boolean summaryFailed) {
        if (state.value(QUEUES).isPresent()) {
            payload.put("recovered", true);
            return;
        }
        if (!state.<Boolean>value(ELIGIBLE).orElse(false)) return;
        var parts = new ArrayList<Part>();
        var reports = state.<List<Map<String, Object>>>value(AgentGraphState.AGENT_REPORTS).orElse(List.of());
        if (!summaryFailed && reports.stream().noneMatch(item -> item.containsKey(RETRY))) return;
        for (var item : reports) {
            boolean done = Boolean.TRUE.equals(item.get("delivered"));
            if (done ? !TeamHandoff.validForSummary(ctx, state, item) : !item.containsKey(RETRY)) return;
            boolean waiting = Boolean.TRUE.equals(item.get(BLOCKED));
            parts.add(new Part(ref(item), String.valueOf(item.get("agent")), !done && !waiting, waiting,
                    fingerprint(item)));
        }
        if (parts.isEmpty() || parts.stream().noneMatch(Part::failed)
                && (!summaryFailed || parts.stream().anyMatch(Part::waiting))) return;
        payload.put(INDEX, new Index(DigestUtil.sha256Hex(state.<String>value(AgentGraphState.INPUT).orElseThrow()),
                ctx.getTaskPlanVersion(), parts));
    }

    /** 同一运行必须只有一份总结。缺失、旧版或已变更的分工均不能产生恢复入口。 */
    public static Index read(List<AiAgentRunStep> rows, String version) {
        var summaries = rows.stream().filter(row -> "summary".equals(row.getNodeName())).toList();
        if (summaries.size() != 1 || version.isEmpty()) return null;
        var raw = summaries.getFirst().getStepOutput();
        if (raw == null || raw.length() > 262_144 || !raw.contains("\"" + INDEX + "\"")) return null;
        var data = AgentJson.readCommand(raw, Map.class).get(INDEX);
        require(data instanceof Map<?, ?>);
        var index = AgentJson.readCommand(AgentJson.write(data), Index.class);
        require(version.equals(index.version()) && index.parts() != null && !index.parts().isEmpty()
                && index.parts().size() <= 240 && index.question() != null && index.parts().stream().allMatch(item ->
                item != null && item.ref() != null && item.name() != null && item.hash() != null));
        return index;
    }

    /** 只在用户明确确认后批量读取专家完成标记。已成功的操作不因标记过期或损坏而回退到重新执行。 */
    public static Plan prepare(AiAgentRun run, String question, List<String> selected, Index index,
                               AiAgentCheckpointMapper mapper) {
        require(index != null && question != null && index.question().equals(DigestUtil.sha256Hex(question)));
        var failed = index.parts().stream().filter(Part::failed).map(Part::ref).toList();
        require(selected != null && failed.isEmpty() == selected.isEmpty() && failed.containsAll(selected)
                && new HashSet<>(selected).size() == selected.size());
        var done = mapper.selectList(new LambdaQueryWrapper<AiAgentCheckpoint>()
                .select(AiAgentCheckpoint::getThreadId, AiAgentCheckpoint::getState)
                .eq(AiAgentCheckpoint::getRunId, run.getId())
                .eq(run.getTenantId() != null, AiAgentCheckpoint::getTenantId, run.getTenantId())
                .eq(AiAgentCheckpoint::getCheckpointId, MysqlCheckpointSaver.DONE_MARKER_ID))
                .stream().collect(Collectors.toMap(AiAgentCheckpoint::getThreadId, Function.identity()));
        var batches = new ArrayList<List<Map<String, Object>>>();
        for (var part : index.parts()) {
            if (part.ref().equals((batches.size() + 1) + ".1")) batches.add(new ArrayList<>());
            require(!batches.isEmpty() && batches.size() < 30);
            var batch = batches.getLast();
            require(batch.size() < TeamTaskPlan.BATCH_LIMIT && part.ref().equals(batches.size() + "." + (batch.size() + 1)));
            var marker = done.get(SupervisorTeamGraph.subThreadId(run.getId(), batches.size(), batch.size()));
            require(marker != null && marker.getState() != null);
            var report = decode(marker);
            require(part.hash().equals(fingerprint(report)) && part.ref().equals(ref(report)));
            var dispatch = new LinkedHashMap<String, Object>();
            if (part.waiting() || selected.contains(part.ref())) {
                require(report.get(RETRY) instanceof Map<?, ?>);
                var frozen = (Map<?, ?>) report.get(RETRY);
                frozen.forEach((key, value) -> dispatch.put(key.toString(), value));
                if (report.containsKey(DOCUMENTS)) dispatch.put(DOCUMENTS, report.get(DOCUMENTS));
            } else {
                // 只保留原位置和报告。未选的失败项继续缺失，依赖它的下游会被交接校验阻断。
                report.remove(RETRY);
                report.remove(DOCUMENTS);
                for (var key : List.of("agentId", "agentCode", "assignment", "round", "deliverable", TeamBatch.DEPENDENCIES)) {
                    dispatch.put(key, report.get(key));
                }
                dispatch.put("agentName", report.get("agent"));
                dispatch.put(ORIGINAL, report);
            }
            require(part.ref().equals(ref(dispatch)) && Objects.equals(asLong(report.get("agentId")), asLong(dispatch.get("agentId"))));
            batch.add(dispatch);
        }
        return new Plan(run, question, index.version(), batches);
    }

    /** 历史损坏时按不可恢复处理，解析异常中的原始任务内容不能出现在接口报错里。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> decode(AiAgentCheckpoint marker) {
        try {
            Map<String, Object> value = AgentJson.readCommand(marker.getState(), Map.class);
            require(value != null);
            return value;
        } catch (JacksonException invalid) {
            throw new BusinessException(409, "无法核对分派完成记录，请刷新会话");
        }
    }

    // 子图与父图经过不同的状态序列化器。对象字段次序不影响语义，数组顺序和字段类型必须保持不变。
    private static String fingerprint(Map<?, ?> item) {
        return DigestUtil.sha256Hex(AgentJson.write(ordered(item)));
    }

    private static Object ordered(Object value) {
        if (value instanceof List<?> list) return list.stream().map(TeamRecovery::ordered).toList();
        if (!(value instanceof Map<?, ?> map)) return value;
        var sorted = new TreeMap<String, Object>();
        map.forEach((key, entry) -> sorted.put(key.toString(), ordered(entry)));
        return sorted;
    }

    private static String ref(Map<?, ?> item) {
        return asInt(item.get("round"), 0) + "." + asInt(item.get("assignment"), 0);
    }

    private static void require(boolean ok) {
        if (!ok) throw new BusinessException(409, "原题、分工或交付记录已变化，无法恢复，请刷新会话");
    }
}
