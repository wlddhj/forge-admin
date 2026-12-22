package com.forge.modules.ai.agent.kernel;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.SupervisorTeamGraph;
import com.forge.modules.ai.agent.graph.TeamRecovery;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Call;
import com.forge.modules.ai.entity.AiAgentCheckpoint;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/** 只读还原即将恢复的调用。禁止从待办自由文本、模型原文或历史步骤猜测审批范围。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentApprovalPreview {
    private static final String SECRET_FIELD = "password|passwd|cookie|authorization|credential|secret|token|api[_-]?key|private[_-]?key";
    private static final Pattern SENSITIVE_KEY = Pattern.compile(SECRET_FIELD, Pattern.CASE_INSENSITIVE);
    // 参数值中可能只是业务名含有 token 等单词。额外拦截赋值、认证头、带账户的网址和常见令牌前缀。
    private static final Pattern SENSITIVE_VALUE = Pattern.compile("(?i)(?:" + SECRET_FIELD + ")[\"']?\\s*[:=]"
            + "|bearer\\s+\\S+|https?://[^/\\s]+@|github_pat_|gh[pousr]_[a-z0-9]{20,}|-----BEGIN [^\\n]*PRIVATE KEY");
    private final AiAgentCheckpointMapper checkpoints;
    private final AiAgentConfigMapper configs;
    private final AiAgentTeamMapper teams;
    private final AiAgentTeamMemberMapper members;
    private final ToolRegistry registry;

    /** stamps 只参与版本计算，不对外返回。空 calls 表示无法完整核实，不能只批准一部分。 */
    public record Batch(List<String> stamps, List<Call> calls) {}

    /** 仅由已核验运行归属和办理资格的服务调用。读取本地目录与当前发起人权限，不发起模型或工具请求。 */
    public Batch read(AiAgentRun run, ToolExecutionContext caller, String firstScope) {
        try {
            return collect(run, caller, firstScope);
        } catch (RuntimeException failure) {
            // 旧检查点损坏、身份撤销或授权已变化时，只能驳回。日志不得输出调用内容。
            log.warn("无法核对对话审批 runId={} type={}", run.getId(), failure.getClass().getSimpleName());
            return new Batch(List.of(), List.of());
        }
    }

    private Batch collect(AiAgentRun run, ToolExecutionContext caller, String firstScope) {
        var root = latest(run, "run-" + run.getId());
        var state = MysqlCheckpointSaver.fromJson(root.getState());
        var batch = new Batch(new ArrayList<>(), new ArrayList<>());
        batch.stamps().add(root.getCheckpointId());
        if (run.getTeamId() == null) {
            require(ConversationalAssistantGraph.NODE_APPROVAL.equals(root.getNextNodeId()));
            var agent = configs.selectById(run.getAgentId());
            require(agent != null && Integer.valueOf(1).equals(agent.getStatus())
                    && ConversationalAssistantGraph.GRAPH_KEY.equals(agent.getGraphKey()));
            var tools = registry.interactiveRun(caller, ConversationalAssistantGraph.isBuiltInAssistant(agent))
                    .forAgent(run.getAgentId(), null, caller, run.getRetryOfRunId() == null ? run.getConversationId() : null);
            append(batch, state, tools, null, firstScope);
        } else {
            require(SupervisorTeamGraph.NODE_EXPERT_POOL.equals(root.getNextNodeId()) && firstScope == null);
            var team = teams.selectById(run.getTeamId());
            require(team != null && Integer.valueOf(1).equals(team.getStatus()));
            int round = ((Number) state.getOrDefault(AgentGraphState.EXPERT_ROUND, 0)).intValue();
            var queue = (List<?>) state.get(AgentGraphState.DISPATCH_QUEUE);
            var base = registry.legacyRun(caller);
            var outer = new AgentGraphState(state);
            var ctx = new AgentGraphContext(AgentGraphRunner.virtualTeamConfig(team), Map.of(), base,
                    event -> { throw new IllegalStateException("审批核验不能执行任务"); }, new AtomicInteger());
            ctx.setTenantId(caller.tenantId());
            ctx.setInvocationScope(caller);
            ctx.bindTeam(team, members.selectList(new LambdaQueryWrapper<AiAgentTeamMember>()
                    .eq(AiAgentTeamMember::getTeamId, team.getId())
                    .eq(run.getTenantId() != null, AiAgentTeamMember::getTenantId, run.getTenantId())), caller);
            var completed = ctx.structuredTeam() ? completed(run, round, queue) : List.<Map<String, Object>>of();
            // 只检查外层本轮分派对应的子图，不能把已完成专家或上轮检查点加入本次审批。
            for (int i = 0; i < queue.size(); i++) {
                // 恢复时沿用的原报告只有完成标记，没有可恢复的决策或待审批子图。
                if (state.containsKey(TeamRecovery.QUEUES) && TeamRecovery.retained(queue.get(i))) continue;
                var sub = latest(run, SupervisorTeamGraph.subThreadId(run.getId(), round, i));
                if (!SupervisorTeamGraph.NODE_EXPERT_APPROVAL.equals(sub.getNextNodeId())) continue;
                var inner = MysqlCheckpointSaver.fromJson(sub.getState());
                var dispatch = (Map<?, ?>) inner.get(SupervisorTeamGraph.SUB_DISPATCH);
                long agentId = ((Number) dispatch.get("agentId")).longValue();
                var agent = configs.selectById(agentId);
                require(ctx.getTeamTools().containsKey(agentId) && agent != null && Integer.valueOf(1).equals(agent.getStatus())
                        && agent.getAgentCode().equals(dispatch.get("agentCode"))
                        && dispatch.equals(queue.get(i)));
                batch.stamps().add(sub.getCheckpointId());
                SupervisorTeamGraph.verifyApprovalInputs(ctx, outer, completed, dispatch);
                append(batch, inner, ctx.toolsFor(agentId), dispatch, null);
            }
        }
        require(!batch.calls().isEmpty());
        return batch;
    }

    /** 暂停时父图只收录此前轮次。同批已交付的来源只认本轮分派对应的完成标记，不能拿其他分支补位。 */
    private List<Map<String, Object>> completed(AiAgentRun run, int round, List<?> queue) {
        require(round > 0 && !queue.isEmpty());
        var threads = new ArrayList<String>();
        for (int i = 0; i < queue.size(); i++) threads.add(SupervisorTeamGraph.subThreadId(run.getId(), round, i));
        var markers = checkpoints.selectList(new LambdaQueryWrapper<AiAgentCheckpoint>()
                .select(AiAgentCheckpoint::getThreadId, AiAgentCheckpoint::getState)
                .eq(AiAgentCheckpoint::getRunId, run.getId())
                .eq(run.getTenantId() != null, AiAgentCheckpoint::getTenantId, run.getTenantId())
                .eq(AiAgentCheckpoint::getCheckpointId, MysqlCheckpointSaver.DONE_MARKER_ID)
                .in(AiAgentCheckpoint::getThreadId, threads));
        var reports = new ArrayList<Map<String, Object>>();
        for (var marker : markers) {
            int slot = threads.indexOf(marker.getThreadId());
            var report = MysqlCheckpointSaver.fromJson(marker.getState());
            require(slot >= 0 && Integer.valueOf(round).equals(report.get("round"))
                    && Integer.valueOf(slot + 1).equals(report.get("assignment"))
                    && ((Map<?, ?>) queue.get(slot)).get("agentId").equals(report.get("agentId")));
            reports.add(report);
        }
        return reports;
    }

    /** 与恢复图一致，按主键降序取最新检查点，排除仅标记已完成的行。 */
    private AiAgentCheckpoint latest(AiAgentRun run, String thread) {
        var row = checkpoints.selectOne(new LambdaQueryWrapper<AiAgentCheckpoint>()
                .eq(AiAgentCheckpoint::getRunId, run.getId()).eq(AiAgentCheckpoint::getThreadId, thread)
                .eq(run.getTenantId() != null, AiAgentCheckpoint::getTenantId, run.getTenantId())
                .ne(AiAgentCheckpoint::getCheckpointId, MysqlCheckpointSaver.DONE_MARKER_ID)
                .orderByDesc(AiAgentCheckpoint::getId).last("LIMIT 1"));
        require(row != null);
        return row;
    }

    private void append(Batch batch, Map<String, Object> state, ToolRegistry tools, Map<?, ?> dispatch, String firstScope) {
        var decision = (Map<?, ?>) state.get(AgentGraphState.DECISION);
        var calls = (List<?>) decision.get("calls");
        require(!calls.isEmpty() && (firstScope == null || calls.size() == 1));
        batch.stamps().add(DigestUtil.sha256Hex(AgentJson.write(List.of(tools.agentId(), tools.accessRevision(), calls))));
        for (var entry : calls) {
            var call = (Map<?, ?>) entry;
            var name = (String) call.get("tool");
            if (firstScope != null) require(firstScope.equals(tools.firstApprovalKey(name)));
            String expert = null;
            if (dispatch != null) {
                var allowed = (List<?>) dispatch.get("allowedTools");
                require(allowed.isEmpty() ? dispatch.get("toolMode") == null || "INHERIT".equals(dispatch.get("toolMode"))
                        : allowed.contains(name));
                expert = (String) dispatch.get("agentName");
            }
            var tool = tools.get(name);
            var definition = tool.definition();
            var args = call.get("args") == null ? Map.of() : (Map<?, ?>) call.get("args");
            boolean external = tool instanceof McpAgentTool || "http_fetch".equals(name);
            String adapter = tool instanceof McpAgentTool mcp ? mcp.adapterId() : null;
            batch.calls().add(new Call(definition.title(), expert, external, adapter, parameters(definition.inputSchema(), args)));
        }
    }

    /** 只显示工具声明的必要输入，按键稳定排序。不能核对或可能含凭据时不返回截断、掩盖后的可批准请求。 */
    private Map<String, String> parameters(Map<String, Object> schema, Map<?, ?> args) {
        var fields = (Map<?, ?>) schema.get("properties");
        if (schema.get("required") instanceof List<?> required) require(args.keySet().containsAll(required));
        var values = new TreeMap<String, String>();
        for (var entry : args.entrySet()) {
            String key = (String) entry.getKey();
            require(fields.containsKey(key) && !key.startsWith("__") && !SENSITIVE_KEY.matcher(key).find());
            Object raw = entry.getValue();
            String text = raw instanceof String str ? str : AgentJson.write(raw);
            require(text.length() <= 4096 && !SENSITIVE_VALUE.matcher(text).find());
            values.put(key, text);
        }
        return values;
    }

    private static void require(boolean valid) {
        if (!valid) throw new BusinessException("无法核对审批范围");
    }
}
