package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.response.AgentChatSources;
import com.forge.modules.ai.dto.response.AgentChatSources.Citation;
import com.forge.modules.ai.dto.response.AgentChatSources.Skill;
import com.forge.modules.ai.dto.response.AgentChatSources.Target;
import com.forge.modules.ai.dto.response.AgentChatSources.TeamResult;
import com.forge.modules.ai.dto.response.AgentChatSources.Tool;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** 只读取本人当轮的归档和本地授权。查看来源及重试预检都不联网、不读取检查点、不触发模型。 */
@Service
@RequiredArgsConstructor
public class AgentChatSourceService {
    private final AiAgentRunService runs;
    private final AiAgentRunMapper records;
    private final AiAgentRunStepMapper steps;
    private final AiAgentConfigMapper agents;
    private final AiAgentTeamMapper teams;
    private final AiAgentTeamService members;
    private final AssistantToolAccess identities;
    private final AgentSkillCatalog catalog;
    private final ToolRegistry registry;
    private final ObjectMapper json;

    /** 每次展开均复核发起人及其当前角色。只读审计入口与资源读取权限相互独立。 */
    public AgentChatSources read(long runId) {
        return inspect(runs.requireOwnedChatRun(runId));
    }

    /** 仅可重新提交同一会话、同一目标的文本问题。授权与原运行状态在确认后重读，数据库唯一键防并发。 */
    public AiAgentRun requireRetry(long runId, Long conversationId, AiAgentConfig agent, AiAgentTeam team) {
        var run = runs.requireOwnedChatRun(runId);
        if (conversationId == null || !conversationId.equals(run.getConversationId())
                || (agent == null) == (team == null)
                || !Objects.equals(run.getAgentId(), agent == null ? null : agent.getId())
                || !Objects.equals(run.getTeamId(), team == null ? null : team.getId())) {
            throw new BusinessException(404, "原对话运行不存在");
        }
        var source = inspect(run);
        if (source.retryRunId() != null) throw new BusinessException(409, "本轮已有重试记录，请刷新会话");
        if (source.retryTarget() == null) throw new BusinessException(403, "当前无权重试或原运行不支持重试");
        return run;
    }

    // 请求权限与实时身份取交集，防止跨节点登录缓存尚未失效时读取已撤销的资源。
    private AgentChatSources inspect(AiAgentRun run) {
        var caller = ToolExecutionContext.of(run.getUserId(), TenantContextHolder.getTenantId());
        var login = permissions();
        return identities.asChatReader(caller, () -> collect(run, caller, login.intersect(permissions())));
    }

    /** 发起人拥有的资源入口。MCP 查询诊断与使用工具分别授权。 */
    private record Access(boolean run, boolean documents, boolean platform, boolean tenant, boolean invoke, boolean trace) {
        Access intersect(Access current) {
            return new Access(run && current.run, documents && current.documents, platform && current.platform,
                    tenant && current.tenant, invoke && current.invoke, trace && current.trace);
        }
    }

    /** 后端确认的当前执行对象，团队只允许查询仍在团队中的成员。 */
    private record Subject(Target target, AiAgentConfig agent, AiAgentTeam team, List<AiAgentTeamMember> roles) {}

    private Subject subject(AiAgentRun run) {
        if (run.getTeamId() == null && run.getAgentId() != null) {
            var agent = agents.selectById(run.getAgentId());
            if (agent != null && Integer.valueOf(1).equals(agent.getStatus())
                    && AiAgentConfig.MODE_LEGACY.equals(agent.getExecutionMode())) {
                return new Subject(new Target(false, agent.getAgentCode(), agent.getAgentName()), agent, null, List.of());
            }
        } else if (run.getTeamId() != null && run.getAgentId() == null) {
            var team = teams.selectById(run.getTeamId());
            if (team != null && Integer.valueOf(1).equals(team.getStatus())) {
                return new Subject(new Target(true, team.getTeamCode(), team.getTeamName()), null, team,
                        members.loadEnabledMembers(team.getId()));
            }
        }
        throw unavailable();
    }

    private Access permissions() {
        return new Access(AssistantAccess.has("ai:agent:run"), AssistantAccess.has("ai:agent:knowledge", "ai:document:query"),
                AssistantAccess.has("ai:skill:query"), AssistantAccess.has("ai:tenant-skill:query"),
                AssistantAccess.has("ai:mcp:invoke"), AssistantAccess.has("ai:mcp:query"));
    }

    private AgentChatSources collect(AiAgentRun run, ToolExecutionContext caller, Access access) {
        // 不加载模型输入、工具入参或未关联的执行节点。
        var rows = steps.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                .select(AiAgentRunStep::getId, AiAgentRunStep::getSeq, AiAgentRunStep::getStepType,
                        AiAgentRunStep::getModelId, AiAgentRunStep::getTokensIn, AiAgentRunStep::getTokensOut,
                        AiAgentRunStep::getToolName, AiAgentRunStep::getNodeName, AiAgentRunStep::getStepOutput, AiAgentRunStep::getStatus,
                        AiAgentRunStep::getErrorMsg)
                .and(q -> q.eq(AiAgentRunStep::getStepType, "TOOL").or().isNotNull(AiAgentRunStep::getModelId)
                        .or(run.getTeamId() != null).eq(run.getTeamId() != null, AiAgentRunStep::getNodeName, "summary"))
                .eq(AiAgentRunStep::getRunId, run.getId())
                .eq(run.getTenantId() != null, AiAgentRunStep::getTenantId, run.getTenantId())
                .orderByAsc(AiAgentRunStep::getSeq, AiAgentRunStep::getId));
        var next = records.selectOne(new LambdaQueryWrapper<AiAgentRun>().select(AiAgentRun::getId)
                .eq(AiAgentRun::getRetryOfRunId, run.getId()).eq(AiAgentRun::getUserId, run.getUserId())
                .eq(run.getTenantId() != null, AiAgentRun::getTenantId, run.getTenantId())
                .eq(AiAgentRun::getTriggerType, "CONVERSATION"));
        var issue = AgentChatIssue.resolve(run, rows);
        var tools = new ArrayList<Tool>();
        List<Skill> skills = List.of();
        boolean restricted = !access.run();
        var calls = rows.stream().filter(row -> "TOOL".equals(row.getStepType())).toList();
        // 换仓或失去调用权后仍可按独立审计权限查询本轮。这里只决定入口，不用旧编码还原仓库。
        boolean trace = access.trace() && run.getTeamId() == null && calls.stream()
                .anyMatch(row -> row.getToolName() != null && row.getToolName().startsWith("mcp_"));
        Target target = null;
        TeamResult teamResult = null;
        if (access.run()) {
            try {
                var subject = subject(run);
                target = subject.target();
                var allowed = subject.roles().stream().map(AiAgentTeamMember::getAgentId).toList();
                var scopes = new HashMap<Long, ToolRegistry>();
                var reader = new TeamSourceReader();
                for (var row : calls) {
                    try {
                        var data = snapshot(row);
                        long id = run.getTeamId() == null ? run.getAgentId() : data.path("agentId").asLong(0);
                        if (run.getTeamId() != null && !allowed.contains(id)) throw unavailable();
                        var scope = scopes.computeIfAbsent(id, key -> scope(subject, run, caller, key));
                        var verified = source(row, data, scope, caller, id, access);
                        tools.add(verified);
                        // 保留工具原本可独立查看的引用。逐条结论要求支持它的所有证据都可核验。
                        if (subject.team() != null && subject.team().getTaskPlan() != null) {
                            reader.record(verified, row.getToolName(), data);
                        }
                    } catch (BusinessException | JacksonException | IllegalArgumentException invalid) {
                        // 单项失效时保留其他可读来源，重试不能绕过这次失权改用同名工具。
                        restricted = true;
                    }
                }
                skills = catalog.sources(run, subject.roles(), json, access.platform(), access.tenant());
                if (subject.team() != null && AiAgentRun.STATUS_SUCCEEDED.equals(run.getStatus())) {
                    teamResult = reader.read(rows, run.getFinalAnswer(), subject.team(), subject.roles(),
                            id -> scopes.computeIfAbsent(id, key -> scope(subject, run, caller, key)), caller);
                    if (teamResult != null && teamResult.hidden() > 0) restricted = true;
                }
            } catch (BusinessException | JacksonException | IllegalArgumentException invalid) {
                restricted = true;
            }
        }
        var models = rows.stream().filter(row -> row.getModelId() != null).toList();
        boolean retry = !restricted && next == null && run.getConversationId() != null && AgentChatIssue.retryable(issue);
        return new AgentChatSources(run.getId().toString(), issue, retry ? target : null,
                run.getRetryOfRunId() == null ? null : run.getRetryOfRunId().toString(),
                next == null ? null : next.getId().toString(), skills, tools, restricted,
                trace, models.size(),
                models.stream().mapToLong(row -> count(row.getTokensIn())).sum(),
                models.stream().mapToLong(row -> count(row.getTokensOut())).sum(), teamResult);
    }

    private ToolRegistry scope(Subject subject, AiAgentRun run, ToolExecutionContext caller, long id) {
        var agent = subject.agent();
        var base = agent != null && ConversationalAssistantGraph.GRAPH_KEY.equals(agent.getGraphKey())
                ? registry.interactiveRun(caller, ConversationalAssistantGraph.isBuiltInAssistant(agent))
                : registry.legacyRun(caller);
        return base.forAgent(id, run.getTeamId(), caller);
    }

    private int count(Integer tokens) {
        return tokens == null ? 0 : Math.max(0, tokens);
    }

    private JsonNode snapshot(AiAgentRunStep row) {
        if (row.getStepOutput() == null || row.getStepOutput().length() > 65_536 || row.getSeq() == null
                || row.getSeq() <= 0 || row.getToolName() == null) throw unavailable();
        var data = json.readTree(row.getStepOutput());
        if (data == null || !data.isObject()) throw unavailable();
        return data;
    }

    private Tool source(AiAgentRunStep step, JsonNode data, ToolRegistry scope, ToolExecutionContext caller,
                        long agent, Access access) {
        var name = step.getToolName();
        scope.checkReplay(name, caller);
        var tool = scope.get(name);
        boolean mcp = tool instanceof McpAgentTool;
        // MCP 编码包含原授权版本和目标仓库，只有完整命中、服务编码一致才可展示本地定义中的仓库。
        if (tool instanceof McpAgentTool external && (!access.invoke()
                || !external.serviceCode().equals(data.path("serviceCode").asText()))) throw unavailable();
        boolean success = "SUCCESS".equals(step.getStatus());
        List<Citation> citations = List.of();
        if (DocumentSearchTool.CODE.equals(name)) {
            if (!access.documents()) throw unavailable();
            if (success) citations = citations(data, scope, agent);
        }
        return new Tool(step.getId().toString(), step.getSeq(), Long.toString(agent), tool.definition().title(),
                mcp, success, citations);
    }

    /** 整批核实文档范围和指纹，保留原下标。这里只返回坐标，点击后原片段接口再次校验。 */
    private List<Citation> citations(JsonNode data, ToolRegistry scope, long agent) {
        var refs = data.path("citations");
        if (data.path("agentId").asLong(0) != agent || !refs.isArray() || refs.size() > 10) throw unavailable();
        var list = new ArrayList<DocumentSearchTool.Citation>();
        for (var ref : refs) {
            if (!ref.isObject()) throw unavailable();
            list.add(json.treeToValue(ref, DocumentSearchTool.Citation.class));
        }
        var receipt = AgentJson.write(new DocumentSearchTool.SearchResult(list, false));
        var labels = scope.evidence(receipt).stream().map(DocumentSearchTool.Evidence::citation).toList();
        var result = new ArrayList<Citation>();
        for (int index = 0; index < list.size(); index++) {
            var ref = list.get(index);
            if (labels.contains(ref.label())) result.add(new Citation(index, Long.toString(ref.documentId()),
                    ref.field(), ref.start(), ref.end()));
        }
        if (!list.isEmpty() && result.isEmpty()) throw unavailable();
        return result;
    }

    private BusinessException unavailable() {
        return new BusinessException(403, "无法核对来源");
    }
}
