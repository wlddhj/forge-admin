package com.forge.modules.ai.agent.tools;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.Candidate;
import com.forge.modules.ai.dto.agent.McpCallDtos.Origin;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工具注册表：Spring Bean 自动收集
 */
@Component
@Slf4j
public class ToolRegistry {

    private final Map<String, AgentTool> tools;
    private final AiMetrics aiMetrics;
    private final AssistantToolAccess assistantAccess;
    private final ToolExecutionContext assistantCaller;
    private final AgentAccessPolicy policy;
    private final AgentAccessPolicy.Scope scope;

    private McpAgentTool.Provider mcp;

    /** 仅容器根目录持有提供者，派生目录不能再次扩张工具范围。 */
    @Autowired
    public void setMcpProvider(McpAgentTool.Provider provider) {
        this.mcp = provider;
    }

    /** 租户配置候选来自本地授权快照，不把实例挂到全局工具目录。 */
    public List<AgentToolDefinition> mcpDefinitions() {
        if (mcp == null || selectedTenant() == null) return List.of();
        return mcp.current().stream().map(AgentTool::definition).toList();
    }

    /** 白名单编辑专用。只从真实工具对象判定仓库范围，避免误认同名的普通服务。 */
    public List<Candidate> mcpCandidates() {
        if (mcp == null || selectedTenant() == null) return List.of();
        return mcp.current().stream().map(ToolApprovals::candidate).toList();
    }

    /** 用户确认到后台执行或审批续跑期间可能发生撤权。分派恢复每次出站前都要求原发起人仍有查询、执行权限。 */
    public void checkRecovery(ToolExecutionContext caller) {
        if (assistantAccess == null || !assistantAccess.asChatReader(caller, () -> AssistantAccess.has("ai:agent:run"))) {
            throw new BusinessException(403, "已无权恢复团队对话");
        }
    }

    /** 仅供独立对话入口。恢复发起人的最新角色，之后仍须按 Agent 白名单逐项收窄。 */
    public ToolRegistry interactiveRun(ToolExecutionContext caller, boolean assistant) {
        var base = assistant ? assistantRun(caller) : legacyRun(caller);
        if (mcp == null || assistantAccess == null || policy == null || !caller.hasUser() || caller.source() != null) {
            return base;
        }
        var active = new ArrayList<AgentTool>(base.tools.values());
        try {
            active.addAll(assistantAccess.asCaller(caller, () -> AssistantAccess.has("ai:mcp:invoke")
                    ? mcp.current() : List.<McpAgentTool>of()));
        } catch (BusinessException denied) {
            if (!Integer.valueOf(403).equals(denied.getCode())) throw denied;
            return base;
        }
        return new ToolRegistry(active, aiMetrics, assistantAccess, base.assistantCaller, policy, null);
    }

    /** 测试便捷构造(无指标) */
    public ToolRegistry(List<AgentTool> toolList) {
        this(toolList, null);
    }

    public ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics) {
        this(toolList, aiMetrics, null);
    }

    ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics, AssistantToolAccess assistantAccess) {
        this(toolList, aiMetrics, assistantAccess, null);
    }

    /** Spring 入口必须注入策略服务，独立单测可使用上述无数据库的构造。 */
    @Autowired
    public ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics, AssistantToolAccess assistantAccess,
                        AgentAccessPolicy policy) {
        this(toolList, aiMetrics, assistantAccess, null, policy, null);
    }

    private ToolRegistry(List<AgentTool> toolList, AiMetrics aiMetrics, AssistantToolAccess assistantAccess,
                         ToolExecutionContext assistantCaller, AgentAccessPolicy policy, AgentAccessPolicy.Scope scope) {
        this.policy = policy;
        this.scope = scope;
        this.tools = toolList.stream()
                .collect(Collectors.toUnmodifiableMap(AgentTool::name, Function.identity()));
        this.aiMetrics = aiMetrics;
        this.assistantAccess = assistantAccess;
        this.assistantCaller = assistantCaller;
    }

    /** 固定当前发起人的工具集合，能力说明、模型工具定义与执行路由共同使用这份目录。 */
    public ToolRegistry legacyRun(ToolExecutionContext caller) {
        return new ToolRegistry(conversationTools().stream().filter(tool -> tool.availableToCaller(caller)).toList(),
                aiMetrics, assistantAccess, null, policy, null);
    }

    /** 通用助手绑定本轮身份，并用该身份一次性筛选有权调用的专用工具。 */
    public ToolRegistry assistantRun(ToolExecutionContext caller) {
        var active = new ArrayList<>(legacyRun(ToolExecutionContext.of(caller.userId())).tools.values());
        var candidates = registeredConversationTools().stream()
                .filter(AgentTool::availableInConversation)
                .filter(AssistantReadTool.class::isInstance).map(AssistantReadTool.class::cast).toList();
        if (assistantAccess != null && !candidates.isEmpty()) {
            try {
                active.addAll(assistantAccess.asCaller(caller,
                        () -> candidates.stream().filter(AssistantReadTool::allowed).toList()));
            } catch (BusinessException denied) {
                if (!Integer.valueOf(403).equals(denied.getCode())) {
                    throw denied;
                }
            }
        }
        return new ToolRegistry(active, aiMetrics, assistantAccess, caller, policy, null);
    }

    /** 当前可配置的通用工具，业务按次授权的工具不公开在这个目录中。 */
    public List<AgentTool> conversationTools() {
        return registeredLegacyTools().stream().filter(AgentTool::availableInConversation).toList();
    }

    /** 团队及其他对话配置仅继承原有通用工具，包含尚处于停用状态的合法编码。 */
    public List<AgentTool> registeredLegacyTools() {
        return registeredConversationTools().stream().filter(tool -> !(tool instanceof AssistantReadTool)).toList();
    }

    /** 管理目录保留通用工具的定义，即使当前部署已停用某个工具。 */
    public List<AgentTool> registeredConversationTools() {
        return tools.values().stream()
                .filter(tool -> tool.definition().scope() == AgentToolDefinition.Scope.CONVERSATION
                        && tool.effect() == Effect.READ)
                .sorted(Comparator.comparing(AgentTool::name)).toList();
    }

    /** 用任务实例提供独立的工具目录，运行期间沿用底座指标。 */
    public ToolRegistry businessRun(List<AgentTool> authorizedTools) {
        return new ToolRegistry(authorizedTools, aiMetrics, null, null, policy, null);
    }

    /** 按 Agent 及团队角色缩小入口候选目录。运行、审批恢复与预览共享，模型不能指定身份。 */
    public ToolRegistry forAgent(Long agentId, Long teamId, ToolExecutionContext caller) {
        return forAgent(agentId, teamId, caller, null);
    }

    /** 只有经运行入口验证归属的独立会话才传入 conversationId。无会话时首次审批退化为每次审批。 */
    public ToolRegistry forAgent(Long agentId, Long teamId, ToolExecutionContext caller, Long conversationId) {
        if (policy == null) {
            // 无策略服务的独立测试环境也不得打开真实的个人文档检索。
            if (!tools.containsKey(DocumentSearchTool.CODE)) return this;
            return new ToolRegistry(tools.values().stream().filter(t -> !(t instanceof DocumentSearchTool)).toList(),
                    aiMetrics, assistantAccess, assistantCaller, null, null);
        }
        if (agentId == null || agentId <= 0) throw new BusinessException(403, "缺少有效 Agent 身份");
        var current = policy.open(agentId, teamId, caller, tools.keySet(), conversationId);
        return new ToolRegistry(availableTools(current.codes()), aiMetrics, assistantAccess, assistantCaller, policy, current);
    }

    /** 能力预览只公开当前发起人的可用文档数量。 */
    public int documentCount() {
        return scope == null ? 0 : scope.documents().size();
    }

    /** 目录使用明确选中的租户；平台未选租户时跳过动态权限查询。 */
    public Long selectedTenant() {
        return policy == null ? Long.valueOf(1) : policy.selectedTenant();
    }

    /** 白名单只能收紧业务入口已验证的候选范围。 */
    public List<String> tenantCodes(long tenant, long agent) {
        return policy == null ? null : policy.codes(policy.find(tenant, agent, 0));
    }

    /** 已撤销或旧版检查点中没有可信定位的片段一律不参与模型请求。 */
    public List<DocumentSearchTool.Evidence> evidence(Object receipt) {
        if (scope == null || !(tools.get(DocumentSearchTool.CODE) instanceof DocumentSearchTool search)
                || !(receipt instanceof String raw)) return List.of();
        try {
            var result = AgentJson.readCommand(raw, DocumentSearchTool.SearchResult.class);
            if (result.citations().isEmpty()) return List.of();
            // LangGraph 的决策及总结回调可能在公共线程池，始终从本轮快照恢复租户并在退出时归还。
            return AgentApprovalQueue.withTenant(scope.caller().tenantId(), () -> {
                var ids = policy.check(scope, DocumentSearchTool.CODE, scope.caller());
                return search.resolve(result, scope.caller(), scope.tenant(), ids);
            });
        } catch (BusinessException denied) {
            if (!Integer.valueOf(403).equals(denied.getCode())) throw denied;
            return List.of();
        } catch (RuntimeException invalid) {
            log.warn("无法核验知识引用 agentId={} cause={}", scope.agent(), invalid.getClass().getSimpleName());
            return List.of();
        }
    }

    /** 步骤使用实际执行目录中的 Agent，团队场景不能采用模型传来的编号。 */
    public Long agentId() {
        return scope == null ? null : scope.agent();
    }

    /** 对话审批读取本次目录对应的白名单版本，未配置时为零。目录变更后旧确认请求失效。 */
    public int accessRevision() {
        return scope == null ? 0 : scope.revision();
    }

    /** 审批中断和从检查点重建的待办均展示本地服务与仓库，不依赖模型解释参数去向。 */
    public String approvalLabel(String name) {
        var tool = tools.get(name);
        if (tool == null) return name;
        String risk = tool.highRisk() ? "高危工具" : ToolApprovals.ALWAYS.equals(approvalMode(tool))
                ? "租户要求每次审批" : "本轮一并确认";
        String label = name + "（" + tool.definition().title() + " · " + risk + "）";
        return tool instanceof McpAgentTool
                ? label + "\n批准后将向该服务发送查询参数，处理后的结果会发给总结模型。" : label;
    }

    /** 查询当前工具的风险，未知工具不推测风险级别。 */
    public AgentToolDefinition.Risk risk(String name) {
        var tool = tools.get(name);
        return tool == null ? null : tool.definition().risk();
    }

    /** 审批凭据复用也须核对本轮白名单，不能从旧凭据恢复已撤权工具的结果。 */
    public void checkReplay(String name, ToolExecutionContext caller) {
        if (scope != null) {
            if (!tools.containsKey(name)) throw new BusinessException(403, "审批工具已不可用");
            policy.check(scope, name, caller);
            if (requiresCaller(get(name))) {
                assistantAccess.asCaller(scope.caller(), () -> {
                    if (get(name) instanceof McpAgentTool external) external.check();
                    if (get(name) instanceof AssistantReadTool assistant && !assistant.allowed()) {
                        throw new BusinessException(403, "当前工具权限已失效");
                    }
                    return true;
                });
            }
        }
    }

    /** 模型读取外部证据前复核用户、租户、工具绑定和服务版本。跨进程失去引用时不自动重查。 */
    public String mcpEvidence(String name, Object reference) {
        if (scope == null || !(tools.get(name) instanceof McpAgentTool external)) return null;
        try {
            return AgentApprovalQueue.withTenant(scope.caller().tenantId(), () -> {
                checkReplay(name, scope.caller());
                return external.evidence(reference);
            });
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    public AgentTool get(String name) {
        AgentTool tool = tools.get(name);
        if (tool == null) {
            throw new BusinessException("未注册的 Agent 工具: " + name);
        }
        return tool;
    }

    /** 带执行上下文的工具执行（不感知上下文的工具经 default 委托保持原行为），含计时指标 */
    public Object execute(String name, Map<String, Object> args, ToolExecutionContext context) {
        return execute(name, args, context, false);
    }

    /** approved 只能由图内本轮审批状态提供，不能来自模型参数。直接调用与断点恢复都须过执行前检查。 */
    public Object execute(String name, Map<String, Object> args, ToolExecutionContext context, boolean approved) {
        return execute(name, args, context, approved, null);
    }

    /** 图内调用传本轮运行主键，只用于关联审计，不能代替原调用人、审批或授权校验。 */
    public Object execute(String name, Map<String, Object> args, ToolExecutionContext context, boolean approved, Long runId) {
        return execute(name, args, context, approved, runId, null);
    }

    /** 可选进度回调只传给本次获授权的 MCP 读取。其他工具和非对话入口沿用原执行逻辑。 */
    public Object execute(String name, Map<String, Object> args, ToolExecutionContext context, boolean approved, Long runId,
                          Consumer<Phase> progress) {
        AgentTool tool = get(name);
        if (tool.effect() == Effect.WRITE) {
            throw new BusinessException("业务写工具必须通过审批命令执行");
        }
        if (!approved && requiresApproval(List.of(name))) throw new BusinessException(403, "当前工具需要人工审批");
        if (aiMetrics == null) {
            return invoke(tool, args, context, approved, runId, progress);
        }
        long start = System.currentTimeMillis();
        try {
            Object result = invoke(tool, args, context, approved, runId, progress);
            aiMetrics.toolCall(name, true, System.currentTimeMillis() - start);
            return result;
        } catch (RuntimeException e) {
            aiMetrics.toolCall(name, false, System.currentTimeMillis() - start);
            throw e;
        }
    }

    private Object invoke(AgentTool tool, Map<String, Object> args, ToolExecutionContext context,
                          boolean approved, Long runId, Consumer<Phase> progress) {
        var ids = scope == null ? List.<Long>of() : policy.check(scope, tool.name(), context);
        if (tool instanceof McpAgentTool external) {
            if (scope == null || scope.teamId() != null || !requiresCaller(tool)) {
                throw new BusinessException(403, "MCP 工具仅限已授权的独立对话");
            }
            var origin = new Origin(runId, approvalMode(tool), approved);
            return assistantAccess.asCaller(scope.caller(),
                    () -> external.read(args, origin, () -> checkReplay(tool.name(), context), progress));
        }
        if (tool instanceof DocumentSearchTool search) {
            if (scope == null) throw new BusinessException(403, "当前 Agent 未绑定个人知识库");
            return search.search(args, context, scope.tenant(), ids);
        }
        if (tool instanceof AssistantReadTool assistantTool) {
            return readAsAssistant(assistantTool, args, context);
        }
        if (tool instanceof TypedReadTool<?, ?>.Binding typed) {
            var params = AgentJson.readToolArguments(args, tool.definition().argumentType());
            return typed.read(params, context);
        }
        // 通用工具也可能在用户停用、入口撤权后才开始执行。业务工具沿用所属模块绑定的资源身份。
        if (requiresCaller(tool)) {
            return assistantAccess.asCaller(scope.caller(), () -> tool.execute(args, context));
        }
        return tool.execute(args, context);
    }

    private boolean requiresCaller(AgentTool tool) {
        return scope != null && scope.caller().hasUser() && scope.caller().source() == null
                && !(tool instanceof DocumentSearchTool)
                && tool.definition().scope() == AgentToolDefinition.Scope.CONVERSATION;
    }

    private Object readAsAssistant(AssistantReadTool tool, Map<String, Object> args, ToolExecutionContext context) {
        if (assistantCaller == null || context == null || !Objects.equals(assistantCaller.userId(), context.userId())) {
            throw new BusinessException(403, "此工具只能在已授权的通用助手中执行");
        }
        if (!args.isEmpty()) {
            throw new BusinessException(400, "此工具不接受参数");
        }
        try {
            return assistantAccess.asCaller(assistantCaller, () -> {
                if (!tool.allowed()) {
                    throw new BusinessException(403, "没有权限查询这项业务数据");
                }
                return tool.read();
            });
        } catch (RuntimeException failure) {
            if (failure instanceof BusinessException denied && Integer.valueOf(403).equals(denied.getCode())) {
                throw new BusinessException(403, "没有权限查询这项业务数据");
            }
            // 查询内部异常只记服务端日志，图内只返回可展示的信息。
            log.warn("助手只读工具查询失败 tool={}", tool.name(), failure);
            throw new BusinessException("暂时无法查询这项业务数据");
        }
    }

    /** null 继承当前运行的全部工具，显式空集合禁止调用任何工具。 */
    public List<AgentTool> availableTools(Collection<String> allowed) {
        return tools.values().stream().filter(tool -> isAllowed(tool.name(), allowed))
                .sorted(Comparator.comparing(AgentTool::name)).toList();
    }

    /**
     * 工具清单描述（注入决策节点提示词）
     */
    public String describeTools() {
        return describeTools(null);
    }

    /**
     * 用与原生调用相同的定义生成 JSON 回退提示词。
     */
    public String describeTools(Collection<String> allowed) {
        StringBuilder sb = new StringBuilder();
        for (AgentTool tool : availableTools(allowed)) {
            var definition = tool.definition();
            sb.append("- ").append(definition.code())
                    .append(approvalHint(tool))
                    .append("：").append(definition.description())
                    .append(" 参数 Schema：").append(AgentJson.write(AgentJson.toolSchema(definition))).append('\n');
        }
        return sb.toString();
    }

    /**
     * 工具是否在白名单内（null 继承本次工具，空集合禁用）
     */
    public boolean isAllowed(String name, Collection<String> allowed) {
        return tools.containsKey(name) && (allowed == null || allowed.contains(name));
    }

    public boolean hasHighRisk(Collection<String> toolNames) {
        return toolNames.stream().map(tools::get).anyMatch(t -> t != null && t.highRisk());
    }

    /** 风险分级不随租户策略改变。审批则按当前工具声明和白名单版本共同计算。 */
    public String approvalMode(AgentTool tool) {
        if (scope == null) return tool.highRisk() ? ToolApprovals.REQUIRED : ToolApprovals.NONE;
        return ToolApprovals.effective(ToolApprovals.candidate(tool), scope.approvals().get(tool.name()));
    }

    /** 能力说明与决策提示共用，避免把租户要求审批的普通只读工具描述成高危工具。 */
    public String approvalHint(AgentTool tool) {
        return switch (approvalMode(tool)) {
            case ToolApprovals.NONE -> "";
            case ToolApprovals.FIRST -> "（同一会话首次查询需人工确认）";
            default -> "（需人工确认）";
        };
    }

    /** 混合调用整批提审。仅单工具、同会话、同版本且允许首次审批的仓库查询可以复用成功记录。 */
    public boolean requiresApproval(Collection<String> names) {
        for (String name : names) {
            var tool = tools.get(name);
            if (tool == null || ToolApprovals.NONE.equals(approvalMode(tool))) continue;
            String key = names.size() == 1 ? firstApprovalKey(name) : null;
            if (key == null || !AgentApprovalQueue.withTenant(scope.caller().tenantId(),
                    () -> policy.approved(scope, name, key))) return true;
        }
        return false;
    }

    /** 工具编码已绑定服务、授权版本、契约和仓库。仅将服务端上下文的摘要写入待办，不持久化查询内容。 */
    public String firstApprovalKey(String name) {
        if (scope == null || scope.teamId() != null || !scope.caller().hasUser() || scope.caller().source() != null
                || scope.conversationId() == null || scope.conversationId() <= 0 || scope.revision() <= 0
                || !(tools.get(name) instanceof McpAgentTool tool) || !ToolApprovals.FIRST.equals(approvalMode(tool))) {
            return null;
        }
        return DigestUtil.sha256Hex(AgentJson.write(List.of(scope.tenant(), scope.caller().userId(), scope.agent(),
                scope.conversationId(), scope.revision(), name)));
    }
}
