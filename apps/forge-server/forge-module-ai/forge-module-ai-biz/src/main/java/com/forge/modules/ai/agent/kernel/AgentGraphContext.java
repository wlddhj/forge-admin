package com.forge.modules.ai.agent.kernel;

import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiModelConfig;
import lombok.Data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 图构建与运行上下文：配置、步骤模型绑定、工具与事件回调；run 级附件缓存（成员索引/子图 saver 等
 * 整 run 复用的非序列化对象，不进 checkpoint state）
 */
@Data
public class AgentGraphContext {

    private final AiAgentConfig agentConfig;

    /** 可选的业务任务取消与授权检查，不进入图状态或检查点。 */
    private Runnable beforeModel;

    /** 在调用模型的实际线程执行，检查失败不能走协议降级或格式重试。 */
    public void checkModelAccess() {
        if (beforeModel != null) beforeModel.run();
    }

    /** 仅交互运行携带的实时读取器，不持有记忆正文，也不写入检查点。 */
    private Supplier<String> longTermReferences;

    /** 每次构造模型请求重新检查记忆，不复用上一次请求的正文。 */
    public String references() {
        return longTermReferences == null ? "" : longTermReferences.get();
    }

    /** 单 Agent 本轮使用的有序技能说明。只在内存中拼接，避免修改全局配置或团队成员提示。 */
    private String skillPrompt = "";

    /** 本轮只读提示，零对应主管，其他键为专家 Agent 编号。并行专家不能修改共享提示。 */
    private Map<Long, String> teamSkillPrompts = Map.of();

    /** 节点名 → 模型配置（model_bindings 解析结果） */
    private final Map<String, AiModelConfig> nodeModels;

    private final ToolRegistry toolRegistry;

    /** 团队专家的独立工具目录，只有非团队运行使用公共目录。 */
    private Map<Long, ToolRegistry> teamTools = Map.of();

    /** 由已校验的分派确定成员，未知成员不能退回团队通用目录。 */
    public ToolRegistry toolsFor(Long agentId) {
        if (teamTools.isEmpty()) return toolRegistry;
        var selected = teamTools.get(agentId);
        if (selected == null) throw new IllegalStateException("未找到授权的团队成员");
        return selected;
    }

    private final Consumer<AgentEvents.AgentEvent> emitter;

    private final java.util.concurrent.atomic.AtomicInteger stepSeq;

    /** 团队协作运行时的团队配置（单 Agent 运行为 null） */
    private AiAgentTeam team;

    /** 团队成员快照（团队协作运行时） */
    private List<AiAgentTeamMember> teamMembers;

    /** 仅本轮已校验的交接规则，旧团队保留原调度方式。 */
    private TeamTaskPlan taskPlan = TeamTaskPlan.OFF;

    /** 当前执行入口读取到的团队分工版本，用于校验旧检查点。 */
    private String taskPlanVersion = "";

    /** 仅显式启用结构化分工的团队需要校验跨轮交接。 */
    public boolean structuredTeam() {
        return !taskPlan.rules().isEmpty();
    }

    /** 运行、审批预览和换节点恢复共用同一套分工与成员授权。每次新建上下文，禁止沿用上次核验的工具范围。 */
    void bindTeam(AiAgentTeam current, List<AiAgentTeamMember> members, ToolExecutionContext caller) {
        team = current;
        teamMembers = members;
        taskPlan = TeamTaskPlan.open(current, members);
        taskPlanVersion = taskPlan.version(members);
        var scopes = new HashMap<Long, ToolRegistry>();
        for (var member : members) {
            scopes.put(member.getAgentId(), toolRegistry.forAgent(member.getAgentId(), current.getId(), caller));
        }
        teamTools = Map.copyOf(scopes);
    }

    /** run 级配置缓存（Agent/模型配置整 run 复用，消灭循环内查库） */
    private RunScopedCache runCache;

    /** runId（子图检查点 threadId 组成部分） */
    private Long runId;

    /** 发起用户（0/空=定时任务/系统触发，工具按全量语义执行） */
    private Long userId;

    /** 旧图自身的租户快照，供框架线程和专家的持久化操作使用。 */
    private Long tenantId;

    /** 业务运行才有的显式授权上下文。 */
    private ToolExecutionContext invocationScope;

    /** 类型化业务调用没有可用工具时，模型直接输出业务结果，由运行时校验。 */
    private boolean directResult;

    /** 仅由业务定义为直接输出对象的节点启用。 */
    private boolean jsonObjectOutput;

    /** 当前是用户与内置通用助手的对话，可直接回答能力说明。 */
    private boolean assistantChat;

    /** 仅审批恢复期间记录工具发出意图和结果，供进程重启后回放。 */
    private ApprovalToolJournal approvalToolJournal;

    /** 本次执行或恢复与上游调用共用的单调时钟截止点。 */
    private long deadlineNanos;

    /** 该运行每轮可执行的工具数。 */
    private int toolsPerStep = Integer.MAX_VALUE;

    /** 需要稳定的结构化工具和结论协议时，从第一轮开始使用 JSON 决策。 */
    private boolean jsonDecisions;

    /** 成功工具的进程内观察回调，值仅返回给该次业务调用方。 */
    private Consumer<ToolObservation> observationConsumer;

    /** 子图检查点 saver 工厂（threadKey → keepOnRelease 的子图 saver），由 Runner 装配 */
    private java.util.function.Function<String, MysqlCheckpointSaver> subSaverFactory;

    private final Map<String, Object> attachments = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    public <T> T attachment(String key) {
        return (T) attachments.get(key);
    }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> optionalAttachment(String key) {
        return (Optional<T>) Optional.ofNullable(attachments.get(key));
    }

    /** 附件缓存（整 run 复用对象的懒加载，如成员索引） */
    public Object computeAttachmentIfAbsent(String key, Supplier<?> loader) {
        return attachments.computeIfAbsent(key, k -> loader.get());
    }

    /** 子图 saver（同一 threadKey 返回同一实例，中断注册与标记写入共享） */
    public MysqlCheckpointSaver subSaver(String threadKey) {
        return subSavers().computeIfAbsent("saver:" + threadKey, k -> subSaverFactory.apply(threadKey));
    }

    @SuppressWarnings("unchecked")
    private Map<String, MysqlCheckpointSaver> subSavers() {
        return (Map<String, MysqlCheckpointSaver>) attachments.computeIfAbsent(
                "subSavers", k -> new ConcurrentHashMap<String, MysqlCheckpointSaver>());
    }

    public void emit(AgentEvents.Type type, String node, String name, Map<String, Object> payload) {
        emitter.accept(new AgentEvents.AgentEvent(type, node, name, payload));
    }

    public int nextSeq() {
        return stepSeq.incrementAndGet();
    }

    /** 给工具提供已绑定的身份和资源，旧调用兼容原有用户语义。 */
    public ToolExecutionContext toolContext() {
        return invocationScope == null ? ToolExecutionContext.of(userId) : invocationScope;
    }

    /** 剩余总体预算。独立图测试可以不设截止点，此时返回 null。 */
    public Duration remainingBudget() {
        if (deadlineNanos == 0L) {
            return null;
        }
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new BusinessException(504, "Agent 运行超时");
        }
        return Duration.ofNanos(remaining);
    }

    /** 同时服从局部阶段限时和整轮预算。 */
    public Duration limitWait(Duration localLimit) {
        Duration remaining = remainingBudget();
        return remaining != null && remaining.compareTo(localLimit) < 0 ? remaining : localLimit;
    }

    /** 将整轮截止点带给模型客户端，包括同一请求的模型重试。 */
    public ChatRequest budgeted(ChatRequest request) {
        return budgeted(request, team == null && agentConfig != null ? agentConfig.getId() : null);
    }

    /** 主管不借用专家身份。专家在进入异步决策与竞速之前固定本次调用的角色。 */
    public ChatRequest budgeted(ChatRequest request, Long memberId) {
        remainingBudget();
        request.setAgentDeadlineNanos(deadlineNanos);
        request.setCostOrigin(new Origin(tenantId, userId, "AGENT", memberId, runId, null, null, List.of()));
        return request;
    }

    /** 在预算内收集结构化结果，避免中止后的迟到工具结果进入业务响应。 */
    public void observeToolResult(int sequence, String toolName, Object value) {
        if (observationConsumer != null) {
            remainingBudget();
            observationConsumer.accept(new ToolObservation(sequence, toolName, value));
        }
    }
}
