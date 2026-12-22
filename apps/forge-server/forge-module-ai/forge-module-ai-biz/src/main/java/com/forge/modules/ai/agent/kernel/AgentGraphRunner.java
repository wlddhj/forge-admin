package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.AgentChatProgress;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.SupervisorTeamGraph;
import com.forge.modules.ai.agent.graph.TeamRecovery;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.task.TaskRunLink;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentDefinition.DecisionProtocol;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.AgentRunEvent;
import com.forge.modules.ai.api.agent.AgentRunRequest;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.AgentRunResult;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiConversationMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AiModelResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.CompileConfig;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.GraphInput;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.RunnableConfig;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Agent 执行器：流式运行 / 中断（人工确认）/ 恢复，步骤事件推送与落库
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentGraphRunner {

    private final AgentGraphRegistry registry;
    private final ToolRegistry toolRegistry;
    private final com.forge.modules.ai.agent.AgentProperties agentProperties;
    private final com.forge.modules.ai.service.AiUsageRecorder usageRecorder;
    private final AiAgentConfigMapper agentConfigMapper;
    private final AiAgentRunMapper runMapper;
    private final AiAgentRunStepMapper runStepMapper;
    private final AiAgentTodoMapper todoMapper;
    private final AiAgentCheckpointMapper checkpointMapper;
    private final AiModelConfigMapper modelConfigMapper;
    private final AiAgentTeamMapper teamMapper;
    private final AiAgentTeamMemberMapper teamMemberMapper;
    private final ObjectMapper objectMapper;
    private final AiConversationMapper conversationMapper;
    private final AiModelResolver modelResolver;
    private final AgentRunLifecycle lifecycle;
    private final AgentSkillCatalog skills;
    private final MemoryRecall memories;

    /** 模型原文和工具领域对象仅供本次业务调用验证。 */
    private static final class BusinessRun {
        private final AgentRunRequest request;
        private final ToolRegistry tools;
        private final long deadlineNanos;
        private final boolean preferFastResponse;
        private final BusinessRunProfile profile;
        /** 试点请求提前解析模型，后续执行直接复用，避免归属核验与实际调用读到两份配置。 */
        private Map<String, AiModelConfig> pilotModels;
        private final ConcurrentLinkedQueue<ToolObservation> observations = new ConcurrentLinkedQueue<>();
        private String answer;
        private final BusinessCompletion complete;

        private BusinessRun(AgentRunRequest request, Integer timeoutSeconds, ToolRegistry tools,
                            boolean preferFastResponse, BusinessRunProfile profile, BusinessCompletion complete) {
            this.complete = complete;
            this.preferFastResponse = preferFastResponse;
            this.profile = profile;
            this.request = request;
            this.tools = tools;
            this.deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        }

        private List<ToolObservation> evidence() {
            return observations.stream().sorted(Comparator.comparingInt(ToolObservation::sequence)).toList();
        }
    }

    /** 原请求线程用模型回答和已完成工具的有序快照决定业务终态。 */
    @FunctionalInterface
    interface BusinessCompletion {
        String apply(AiAgentRun run, String answer, List<ToolObservation> observations);
    }

    /** 业务入口复用单 Agent 图、统一运行和步骤记录。 */
    AgentRunResult runBusiness(AiAgentConfig config, AgentRunRequest request,
                               Consumer<AgentRunEvent> observer) {
        return runBusiness(config, request, observer, false, null, null, null);
    }

    /** 结构校验和业务提议在运行被记为成功之前处理。待审批状态由提议事务写入。 */
    AgentRunResult runBusiness(AiAgentConfig config, AgentRunRequest request, Consumer<AgentRunEvent> observer,
                               boolean preferFastResponse, BusinessRunProfile profile, RunGuard guard,
                               BusinessCompletion complete) {
        BusinessRun business = new BusinessRun(request, config.getTimeoutSeconds(), toolRegistry.businessRun(request.tools()),
                preferFastResponse, profile, complete);
        AiAgentRun run = runSingle(config, null, request.scope().userId(), "BUSINESS", request.input(),
                List.of(), event -> {
                    if (observer != null) {
                        observer.accept(new AgentRunEvent(event.type().name(), event.node(), event.name(), event.payload()));
                    }
                }, business, guard, null, null);
        AgentFailureCode failure = run.getFailureCode() == null ? null : AgentFailureCode.valueOf(run.getFailureCode());
        return new AgentRunResult(run.getId(), run.getStatus(), business.answer, business.evidence(), run.getErrorMsg(), failure);
    }

    /**
     * 流式执行：返回最终状态（SUCCEEDED/WAITING_APPROVAL/FAILED）
     */
    public AiAgentRun runStream(AiAgentConfig agentConfig, Long conversationId, Long userId,
                                String triggerType, String input, List<String> images,
                                Consumer<AgentEvents.AgentEvent> sseEmitter) {
        return runStream(agentConfig, conversationId, userId, triggerType, input, images, sseEmitter, null);
    }

    /** 交互对话可显式关联一个本人方法，图状态仅保留运行坐标。 */
    public AiAgentRun runStream(AiAgentConfig agentConfig, Long conversationId, Long userId,
                                String triggerType, String input, List<String> images,
                                Consumer<AgentEvents.AgentEvent> sseEmitter, Selection choice) {
        requireLegacy(agentConfig);
        requireConversationOwner(conversationId, userId);
        return runSingle(agentConfig, conversationId, userId, triggerType, input, images, sseEmitter, null, null, choice, null);
    }

    /** 仅供已确认且复核通过的对话重试。保留会话并创建新运行，不使用原检查点、图片或一次性个人方法。 */
    public AiAgentRun retryChat(AiAgentRun original, AiAgentConfig config, AiAgentTeam team, String input,
                                Consumer<AgentEvents.AgentEvent> emitter) {
        Long conversation = original.getConversationId();
        Long user = original.getUserId();
        requireConversationOwner(conversation, user);
        if (team != null) {
            return runTeam(team, conversation, user, "CONVERSATION", input, null, emitter, null, null, original.getId(), null);
        }
        requireLegacy(config);
        return runSingle(config, conversation, user, "CONVERSATION", input, null, emitter, null, null, null, original.getId());
    }

    /** 统一任务入口只允许通用 Agent 或团队。固定无会话、无个人身份，不能借用提交人权限。 */
    public AiAgentRun runScheduled(AiAgentConfig config, AiAgentTeam team, String trigger, String input, RunGuard guard) {
        if ((config == null) == (team == null) || guard == null
                || !("SCHEDULED".equals(trigger) || "MANUAL".equals(trigger))) {
            throw new BusinessException("任务执行目标或触发参数无效");
        }
        if (team != null) return runTeam(team, null, 0L, trigger, input, null, event -> { }, guard, null, null, null);
        requireLegacy(config);
        return runSingle(config, null, 0L, trigger, input, null, event -> { }, null, guard, null, null);
    }

    private AiAgentRun runSingle(AiAgentConfig agentConfig, Long conversationId, Long userId,
                                 String triggerType, String input, List<String> images,
                                 Consumer<AgentEvents.AgentEvent> emitter, BusinessRun business, RunGuard guard, Selection choice, Long retryOf) {
        AiAgentRun run = new AiAgentRun();
        run.setAgentId(agentConfig.getId());
        run.setConversationId(conversationId);
        run.setRetryOfRunId(retryOf);
        run.setUserId(userId);
        run.setTriggerType(triggerType == null ? "CONVERSATION" : triggerType);
        run.setStatus(AiAgentRun.STATUS_RUNNING);
        if (business == null) {
            run.setInputSummary(input != null && input.length() > 400 ? input.substring(0, 400) : input);
        } else {
            run.setTenantId(business.request.scope().tenantId());
            run.setParentTaskId(TaskRunLink.parentId(run.getTenantId(), userId));
            run.setInputSummary(agentConfig.getAgentName());
            if (business.profile != null) run.setExecutionProfile(objectMapper.writeValueAsString(business.profile));
        }
        run.setStartTime(LocalDateTime.now());
        var override = skills.override(agentConfig);
        if (business != null && business.profile != null && business.profile.observation() != null) {
            var cache = new RunScopedCache(agentConfigMapper, modelConfigMapper, modelResolver);
            business.pilotModels = cache.resolveNodeModels(agentConfig, objectMapper, business.preferFastResponse, false).models();
            run.setPilotBatchId(business.profile.observation().match(business.pilotModels.get("decision"), override));
        }
        if (override.isPresent()) {
            lifecycle.insertWithSkills(run, () -> skills.snapshotOverride(override.get(), run, objectMapper));
        } else if (AgentSkillCatalog.hasPlatformBinding(agentConfig)) {
            // 发布行锁在插入后立即释放，模型调用不进入此事务。
            lifecycle.insertWithSkills(run, () -> skills.snapshot(agentConfig, run, objectMapper));
        } else {
            skills.snapshot(agentConfig, run, objectMapper);
            runMapper.insert(run);
        }
        lifecycle.started(run);

        try {
            // 任务关联失败或已取消时走既有失败收尾，禁止继续调用模型。
            if (guard != null) guard.started().accept(run.getId());
            Map<String, Object> state = initialState(input, images);
            // 只为交互运行选择记忆和方法。审批恢复时跳过注册，按原运行坐标复核。
            if ("CONVERSATION".equals(run.getTriggerType())) memories.register(run, choice);
            String memory = buildConversationMemory(conversationId, userId);
            if (memory != null) {
                state.put(AgentGraphState.CONVERSATION_MEMORY, memory);
            }
            return execute(run, agentConfig, GraphInput.args(state), emitter, null, null, business, null, guard);
        } catch (Exception e) {
            if (business != null) {
                var failure = businessFailureCode(e);
                String reason = failure.message();
                run.setFailureCode(failure.name());
                run.setFinalAnswer(null);
                log.warn("Agent 运行失败 runId={} agentCode={} status=FAILED reason={} errorType={}",
                        run.getId(), agentConfig.getAgentCode(), reason, e.getClass().getSimpleName());
                return finishRun(run, AiAgentRun.STATUS_FAILED, reason);
            }
            log.error("Agent 运行失败 runId={}", run.getId(), e);
            if ("CONVERSATION".equals(run.getTriggerType())) run.setFailureCode(AgentChatIssue.classify(e, false));
            return finishRun(run, AiAgentRun.STATUS_FAILED, e.getMessage());
        } finally {
            lifecycle.stopped(run);
        }
    }

    /**
     * 团队协作流式执行：Supervisor 调度多个专家子 Agent（images 经 multimodal 节点识别后参与调度）
     */
    public AiAgentRun runTeamStream(AiAgentTeam team, Long conversationId, Long userId,
                                    String triggerType, String input, List<String> images,
                                    Consumer<AgentEvents.AgentEvent> sseEmitter) {
        return runTeamStream(team, conversationId, userId, triggerType, input, images, sseEmitter, null);
    }

    /** 交互对话可显式关联一个本人方法，图状态仅保留运行坐标。 */
    public AiAgentRun runTeamStream(AiAgentTeam team, Long conversationId, Long userId,
                                    String triggerType, String input, List<String> images,
                                    Consumer<AgentEvents.AgentEvent> sseEmitter, Selection choice) {
        return runTeam(team, conversationId, userId, triggerType, input, images, sseEmitter, null, choice, null, null);
    }

    /** 仅接受已按本人身份核对的分派。与整轮重试共用原运行唯一键，创建成功前不启动任何成员或模型。 */
    public AiAgentRun recoverTeam(TeamRecovery.Plan recovery, AiAgentTeam team, Consumer<AgentEvents.AgentEvent> emitter) {
        var original = recovery.original();
        if (!Objects.equals(team.getId(), original.getTeamId())
                || TenantContextHolder.isIgnore() || TenantContextHolder.getTenantId() != null
                && !Objects.equals(original.getTenantId(), TenantContextHolder.getTenantId())) {
            throw new BusinessException(404, "原对话运行不存在");
        }
        return runTeam(team, original.getConversationId(), original.getUserId(), "CONVERSATION", recovery.question(),
                null, emitter, null, null, original.getId(), recovery);
    }

    private AiAgentRun runTeam(AiAgentTeam team, Long conversationId, Long userId, String triggerType,
                               String input, List<String> images, Consumer<AgentEvents.AgentEvent> sseEmitter,
                               RunGuard guard, Selection choice, Long retryOf, TeamRecovery.Plan recovery) {
        requireConversationOwner(conversationId, userId);
        List<AiAgentTeamMember> members = teamMemberMapper.selectList(
                new LambdaQueryWrapper<AiAgentTeamMember>()
                        .eq(AiAgentTeamMember::getTeamId, team.getId())
                        .orderByAsc(AiAgentTeamMember::getSortOrder));
        if (members.isEmpty()) {
            throw new BusinessException("团队没有配置成员，无法执行协作");
        }

        requireLegacyMembers(members);
        var plan = TeamTaskPlan.open(team, members);
        if (recovery != null && !recovery.version().equals(plan.version(members))) {
            throw new BusinessException(403, "分工已变更，无法继续恢复");
        }
        AiAgentRun run = new AiAgentRun();
        run.setTeamId(team.getId());
        run.setConversationId(conversationId);
        run.setRetryOfRunId(retryOf);
        run.setUserId(userId);
        run.setTriggerType(triggerType == null ? "CONVERSATION" : triggerType);
        run.setStatus(AiAgentRun.STATUS_RUNNING);
        run.setInputSummary(input != null && input.length() > 400 ? input.substring(0, 400) : input);
        run.setStartTime(LocalDateTime.now());
        lifecycle.insertWithSkills(run, () -> {
            skills.snapshotTeam(members, run, objectMapper);
            if (recovery != null && !Objects.equals(run.getExecutionProfile(), recovery.original().getExecutionProfile())) {
                throw new BusinessException(403, "团队技能已变更，无法继续恢复");
            }
        });
        lifecycle.started(run);
        try {
            if (guard != null) guard.started().accept(run.getId());
            Map<String, Object> state = initialState(input, images);
            state.put(AgentGraphState.TEAM_ID, team.getId());
            if (!plan.rules().isEmpty()) {
                state.put(AgentGraphState.TASK_PLAN_VERSION, plan.version(members));
                if (recovery != null) {
                    state.put(TeamRecovery.QUEUES, recovery.queues());
                } else if (retryOf == null && conversationId != null && "CONVERSATION".equals(triggerType)
                        && choice == null && (images == null || images.isEmpty())) {
                    state.put(TeamRecovery.ELIGIBLE, true);
                }
            }
            state.put(AgentGraphState.AGENT_REPORTS, List.of());
            state.put(AgentGraphState.EXPERT_STEPS, 0);
            state.put(AgentGraphState.DISPATCH_QUEUE, List.of());
            state.put(AgentGraphState.EXPERT_ROUND, 0);
            // 只为交互运行选择记忆和方法。审批恢复时跳过注册，按原运行坐标复核。
            if ("CONVERSATION".equals(run.getTriggerType())) memories.register(run, choice);
            // 避免把原轮未完成的回答或后续新增对话当成恢复的依据。
            String memory = recovery == null ? buildConversationMemory(conversationId, userId) : null;
            if (memory != null) state.put(AgentGraphState.CONVERSATION_MEMORY, memory);
            return execute(run, virtualTeamConfig(team), GraphInput.args(state), sseEmitter, team, members, null, null, guard);
        } catch (Exception e) {
            log.error("Agent 团队运行失败 runId={} team={}", run.getId(), team.getTeamCode(), e);
            if ("CONVERSATION".equals(run.getTriggerType())) run.setFailureCode(AgentChatIssue.classify(e, false));
            return finishRun(run, AiAgentRun.STATUS_FAILED, e.getMessage());
        } finally {
            lifecycle.stopped(run);
        }
    }

    /**
     * 团队配置映射为虚拟 Agent 配置（复用单 Agent 执行链：graphKey/模型绑定/轮次上限）
     */
    private AiAgentConfig virtualTeamConfig(AiAgentTeam team) {
        AiAgentConfig config = new AiAgentConfig();
        config.setAgentCode(team.getTeamCode());
        config.setAgentName(team.getTeamName());
        config.setGraphKey(SupervisorTeamGraph.GRAPH_KEY);
        config.setSystemPrompt(team.getSupervisorPrompt());
        config.setModelBindings(team.getModelBindings());
        config.setMaxSteps(team.getMaxRounds());
        return config;
    }

    /**
     * 人工确认后恢复执行
     */
    public AiAgentRun resume(Long runId, boolean approved, Consumer<AgentEvents.AgentEvent> sseEmitter) {
        return resume(runId, approved, sseEmitter, null);
    }

    /** 由持久化恢复队列调用，检查点与终态只允许当前租约持有者提交。 */
    public AiAgentRun resume(AgentApprovalQueue.Lease lease, Consumer<AgentEvents.AgentEvent> sseEmitter) {
        return resume(lease.runId(), lease.approved(), sseEmitter, lease);
    }

    private AiAgentRun resume(Long runId, boolean approved, Consumer<AgentEvents.AgentEvent> sseEmitter,
                              AgentApprovalQueue.Lease lease) {
        AiAgentRun run = runMapper.selectById(runId);
        if (run == null) {
            throw new BusinessException("运行记录不存在");
        }
        if (!AiAgentRun.STATUS_RUNNING.equals(run.getStatus())) {
            throw new BusinessException("运行不在恢复状态");
        }
        AiAgentConfig agentConfig;
        AiAgentTeam team = null;
        List<AiAgentTeamMember> members = null;
        if (run.getTeamId() != null) {
            team = teamMapper.selectById(run.getTeamId());
            if (team == null || !Integer.valueOf(1).equals(team.getStatus())) {
                throw new BusinessException(403, "Agent 团队已停用或已移除，审批恢复已终止");
            }
            members = teamMemberMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiAgentTeamMember>()
                            .eq(AiAgentTeamMember::getTeamId, team.getId())
                            .orderByAsc(AiAgentTeamMember::getSortOrder));
            requireLegacyMembers(members);
            agentConfig = virtualTeamConfig(team);
        } else {
            agentConfig = agentConfigMapper.selectById(run.getAgentId());
            if (agentConfig == null || !Integer.valueOf(1).equals(agentConfig.getStatus())) {
                throw new BusinessException(403, "Agent 已停用或已移除，审批恢复已终止");
            }
            requireLegacy(agentConfig);
        }
        try {
            Map<String, Object> resumeUpdate = new HashMap<>();
            if (team != null) {
                resumeUpdate.put(AgentGraphState.EXPERT_APPROVAL, approved ? "APPROVED" : "REJECTED");
            } else {
                resumeUpdate.put(AgentGraphState.APPROVAL, approved ? "APPROVED" : "REJECTED");
            }
            return execute(run, agentConfig, GraphInput.resume(resumeUpdate), sseEmitter, team, members, null, lease, null);
        } catch (Exception e) {
            if (lease != null) throw e;
            log.error("Agent 恢复失败 runId={}", run.getId(), e);
            if ("CONVERSATION".equals(run.getTriggerType())) run.setFailureCode(AgentChatIssue.classify(e, false));
            return finishRun(run, AiAgentRun.STATUS_FAILED, e.getMessage());
        }
    }

    /** 会话由服务端创建，运行和记忆读取都按当前用户及租户隔离。 */
    private void requireConversationOwner(Long conversationId, Long userId) {
        if (conversationId != null) {
            var conversation = conversationMapper.selectById(conversationId);
            if (conversation == null || userId == null || !Objects.equals(conversation.getUserId(), userId)) {
                throw new BusinessException(403, "当前用户无法运行该会话");
            }
        }
    }

    /** 所有旧入口通过配置的执行模式隔离业务专用 Agent。 */
    private void requireLegacy(AiAgentConfig config) {
        if (!AiAgentConfig.MODE_LEGACY.equals(config.getExecutionMode())) {
            throw new BusinessException(403, "当前入口无法运行该 Agent");
        }
    }

    private void requireLegacyMembers(List<AiAgentTeamMember> members) {
        var ids = members.stream().map(AiAgentTeamMember::getAgentId).distinct().toList();
        if (!ids.isEmpty()) {
            agentConfigMapper.selectByIds(ids).forEach(this::requireLegacy);
        }
    }

    /** 结构化分派跨越模型、审批与工具执行。按运行租户重新读取成员和规则，撤销或替换任一角色后禁止沿用旧交接。 */
    private void checkTeamPlan(Long teamId, String version) {
        var current = teamMapper.selectById(teamId);
        var roles = teamMemberMapper.selectList(new LambdaQueryWrapper<AiAgentTeamMember>()
                .eq(AiAgentTeamMember::getTeamId, teamId));
        if (current == null || !Integer.valueOf(1).equals(current.getStatus())
                || !version.equals(TeamTaskPlan.open(current, roles).version(roles))) {
            throw new BusinessException(403, "团队分工已变更，请重新发起运行");
        }
        var agents = agentConfigMapper.selectByIds(roles.stream().map(AiAgentTeamMember::getAgentId).toList());
        if (agents.size() != roles.size() || agents.stream().anyMatch(a -> !Integer.valueOf(1).equals(a.getStatus()))) {
            throw new BusinessException(403, "团队成员已失效");
        }
        agents.forEach(this::requireLegacy);
    }

    // ========== 内部 ==========

    private AiAgentRun execute(AiAgentRun run, AiAgentConfig agentConfig, GraphInput graphInput,
                               Consumer<AgentEvents.AgentEvent> sseEmitter, AiAgentTeam team,
                               List<AiAgentTeamMember> teamMembers, BusinessRun business, AgentApprovalQueue.Lease lease,
                               RunGuard guard) {
        long started = System.nanoTime();
        Integer configuredTimeout = agentConfig.getTimeoutSeconds();
        int timeoutSeconds = Math.max(1, configuredTimeout == null ? agentProperties.getRunTimeoutSeconds() : configuredTimeout);
        long deadline = business == null ? started + TimeUnit.SECONDS.toNanos(timeoutSeconds) : business.deadlineNanos;
        log.info("Agent 编排开始 runId={} agentCode={} graph={} trigger={} maxSteps={} timeoutSeconds={}",
                run.getId(), agentConfig.getAgentCode(), agentConfig.getGraphKey(), run.getTriggerType(),
                agentConfig.getMaxSteps(), timeoutSeconds);
        StepRecorder stepRecorder = new StepRecorder(run.getId(),
                run.getUserId() == null ? 0L : run.getUserId(),
                runStepMapper, objectMapper, agentProperties.getStepBatchSize(), usageRecorder);
        // 恢复阶段逐节点落库。正常团队运行仍节流，在首次审批中断前强制保存。
        MysqlCheckpointSaver saver = new MysqlCheckpointSaver(checkpointMapper, run.getId(),
                team != null && lease == null ? Math.max(1, agentProperties.getCheckpointIntervalTeam()) : 1, lease != null, lease);
        String status = AiAgentRun.STATUS_FAILED;
        try {
            AiAgentRun result = doExecute(run, agentConfig, graphInput, sseEmitter, team, teamMembers,
                    stepRecorder, saver, business, lease, deadline, guard);
            status = result.getStatus();
            return result;
        } finally {
            log.info("Agent 编排结束 runId={} agentCode={} status={} durationMs={}", run.getId(),
                    agentConfig.getAgentCode(), status, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            // 任何退出路径（成功/中断/异常）保证恢复点与缓冲步骤落库（released 后 no-op）
            RunnableConfig config = RunnableConfig.builder().threadId("run-" + run.getId()).build();
            if (business == null && lease == null) {
                saver.flush(config);
            }
            flushSteps(stepRecorder, run.getId());
        }
    }

    /** 在写入终态前提交缓冲步骤，避免订阅已结束才出现此前的步骤。观测写入失败不改变业务结论。 */
    private void flushSteps(StepRecorder recorder, long runId) {
        try {
            recorder.flush();
        } catch (RuntimeException e) {
            log.error("运行步骤落库失败 runId={}", runId, e);
        }
    }

    private AiAgentRun doExecute(AiAgentRun run, AiAgentConfig agentConfig, GraphInput graphInput,
                                 Consumer<AgentEvents.AgentEvent> sseEmitter,
                                 AiAgentTeam team, List<AiAgentTeamMember> teamMembers,
                                 StepRecorder stepRecorder, MysqlCheckpointSaver saver, BusinessRun business,
                                 AgentApprovalQueue.Lease lease, long deadline, RunGuard guard) {
        boolean assistantChat = business == null && team == null && "CONVERSATION".equals(run.getTriggerType())
                && run.getUserId() != null && run.getUserId() > 0
                && ConversationalAssistantGraph.isBuiltInAssistant(agentConfig);
        var caller = business == null ? ToolExecutionContext.of(run.getUserId(), TenantContextHolder.getTenantId())
                : business.request.scope();
        // 审批恢复与首次运行共用入口，团队、租户调度和业务触发不能继承个人 MCP 权限。
        boolean interactive = business == null && team == null && "CONVERSATION".equals(run.getTriggerType())
                && caller.hasUser() && ConversationalAssistantGraph.GRAPH_KEY.equals(agentConfig.getGraphKey());
        var candidates = business != null ? business.tools : interactive
                ? toolRegistry.interactiveRun(caller, assistantChat) : toolRegistry.legacyRun(caller);
        // 团队按成员分别收窄，禁止把任何专家的文档共享给其他专家。
        var activeTools = team == null ? candidates.forAgent(run.getAgentId(), null, caller,
                // 主动重试和它后续的审批恢复都不借用此前的 FIRST 授权，也不产生可供其他轮复用的凭据。
                interactive && run.getRetryOfRunId() == null ? run.getConversationId() : null) : candidates;
        Consumer<AgentEvents.AgentEvent> emitter = event -> {
            lifecycle.step(caller.tenantId(), run.getId(), event, lease);
            logStep(run.getId(), event, activeTools);
            if (business == null) {
                stepRecorder.record(event);
                // 首次 SSE 和审批恢复的 WebSocket 共用出口，投影前保留审计所需的原始结果。
                var visible = "CONVERSATION".equals(run.getTriggerType())
                        ? AgentChatProgress.live(run.getId(), event) : event;
                if (visible != null) sseEmitter.accept(visible);
                return;
            }
            AgentEvents.AgentEvent audit = businessAuditEvent(event);
            if (audit != null) {
                stepRecorder.record(audit);
                try {
                    sseEmitter.accept(audit);
                } catch (RuntimeException e) {
                    log.warn("业务 Agent 事件回调失败 runId={}", run.getId());
                }
            }
        };

        RunScopedCache runCache = new RunScopedCache(agentConfigMapper, modelConfigMapper, modelResolver);
        var nodeModels = business != null && business.pilotModels != null ? business.pilotModels
                : runCache.resolveNodeModels(agentConfig, objectMapper,
                        business != null && business.preferFastResponse, assistantChat).models();
        if (business != null && business.profile != null && business.profile.maxOutputTokens() != null) {
            nodeModels.replaceAll((node, model) -> modelResolver.withOutputTokenLimit(model, business.profile.maxOutputTokens()));
        }
        AgentGraphContext ctx = new AgentGraphContext(
                agentConfig, nodeModels,
                activeTools, emitter, new AtomicInteger(lease != null ? lastSequence(run.getId())
                        : team != null && run.getRetryOfRunId() != null ? lastSequence(run.getRetryOfRunId()) : 0));
        ctx.setDeadlineNanos(deadline);
        if (guard != null) ctx.setBeforeModel(guard.beforeModel());
        // 审批可能跨越改绑或部署。只按原快照还原方法，团队图仍按成员原配置执行。
        if (team == null) {
            ctx.setSkillPrompt(skills.prompt(run.getExecutionProfile(), objectMapper));
        } else {
            ctx.setTeamSkillPrompts(skills.teamPrompts(run, teamMembers, objectMapper));
            var memberTools = new HashMap<Long, ToolRegistry>();
            for (var member : teamMembers) {
                memberTools.put(member.getAgentId(), candidates.forAgent(member.getAgentId(), team.getId(), caller));
            }
            ctx.setTeamTools(Map.copyOf(memberTools));
        }
        if (business == null && "CONVERSATION".equals(run.getTriggerType())) {
            ctx.setLongTermReferences(memories.agent(run));
        }
        ctx.setAssistantChat(assistantChat);
        ctx.getNodeModels().forEach((node, model) ->
                log.info("Agent 模型绑定 runId={} node={} modelId={} modelCode={} thinkingDisabled={} reasoningEffort={}",
                        run.getId(), node, model.getId(), model.getModelCode(),
                        Integer.valueOf(1).equals(model.getThinkingDisabled()), model.getReasoningEffort()));
        if (business != null) {
            ctx.setInvocationScope(business.request.scope());
            ctx.setJsonDecisions(business.profile != null && business.profile.decisionProtocol() == DecisionProtocol.JSON);
            ctx.setDirectResult(business.complete != null && business.request.tools().isEmpty());
            ctx.setJsonObjectOutput(ctx.isDirectResult() && business.request.jsonObjectOutput());
            ctx.setToolsPerStep(agentConfig.getToolsPerStep());
            ctx.setObservationConsumer(business.observations::add);
        }
        ctx.remainingBudget();
        ctx.setRunCache(runCache);
        ctx.setRunId(run.getId());
        ctx.setUserId(run.getUserId());
        ctx.setTenantId(TenantContextHolder.getTenantId());
        if (lease != null) ctx.setApprovalToolJournal(new ApprovalToolJournal(lease, checkpointMapper, objectMapper));
        ctx.setSubSaverFactory(threadKey -> AgentApprovalQueue.withTenant(ctx.getTenantId(),
                () -> new MysqlCheckpointSaver(checkpointMapper, run.getId(), 1, true, lease)));
        if (team != null) {
            ctx.setTeam(team);
            ctx.setTeamMembers(teamMembers);
            var plan = TeamTaskPlan.open(team, teamMembers);
            if (!plan.rules().isEmpty()) {
                ctx.setTaskPlan(plan);
                ctx.setTaskPlanVersion(plan.version(teamMembers));
                var original = ctx.getBeforeModel();
                // 保留任务入口的授权及取消检查，框架线程不继承请求的租户上下文。
                ctx.setBeforeModel(() -> {
                    if (original != null) original.run();
                    AgentApprovalQueue.withTenant(ctx.getTenantId(), () -> {
                        if (run.getRetryOfRunId() != null) toolRegistry.checkRecovery(caller);
                        checkTeamPlan(team.getId(), ctx.getTaskPlanVersion());
                        return null;
                    });
                });
            }
        }

        AgentGraphDefinition definition = registry.get(agentConfig.getGraphKey());
        int maxSteps = agentConfig.getMaxSteps() == null ? 8 : agentConfig.getMaxSteps();
        // 外层团队图每轮 = supervisor + expert_pool 两节点；专家子图独立编译（各自 maxSteps*3 上限）
        int recursionLimit;
        if (business != null || assistantChat) {
            // 图还要经过起点、图片检查、总结与终点，低步数配置也应能完成最后一次工具后的回答。
            recursionLimit = maxSteps * 3 + 5;
        } else if (team != null) {
            recursionLimit = maxSteps * 3 + 10;
        } else {
            recursionLimit = maxSteps * 3;
        }
        CompiledGraph<AgentGraphState> app;
        try {
            // releaseThread(false)：动态中断（框架吞异常正常收流）不触发检查点清理，保证审批恢复点；
            // 成功路径由 reachedEnd 后显式 deleteThread 清理
            var compile = CompileConfig.builder().recursionLimit(recursionLimit).releaseThread(false);
            // 只读业务图无需恢复。原始消息、工具投影和模型回答仅保留在进程内。
            if (business == null) {
                compile.checkpointSaver(saver);
            }
            app = definition.build(ctx).compile(compile.build());
        } catch (org.bsc.langgraph4j.GraphStateException e) {
            throw new BusinessException("编排图构建失败: " + e.getMessage());
        }

        String threadId = "run-" + run.getId();
        RunnableConfig config = RunnableConfig.builder().threadId(threadId).build();
        if (lease != null) {
            prepareApprovalRecovery(app, config, saver, ctx, team != null, lease);
            graphInput = GraphInput.resume();
        }

        boolean reachedEnd = false;
        String finalAnswer = null;
        try {
            Iterator<NodeOutput<AgentGraphState>> iterator = app.stream(graphInput, config).iterator();
            while (true) {
                ctx.remainingBudget();
                if (!iterator.hasNext()) break;
                NodeOutput<AgentGraphState> out = iterator.next();
                if (out.isEND()) {
                    reachedEnd = true;
                    finalAnswer = out.state().value(AgentGraphState.FINAL_ANSWER)
                            .map(String::valueOf).orElse(null);
                } else {
                    run.setLastNode(out.node());
                }
            }
        } catch (RuntimeException streamError) {
            ctx.remainingBudget();
            if (business == null && containsInterrupt(streamError)) {
                return pauseForApproval(run, config, saver, stepRecorder, lease, emitter, ctx, extractInterruptReason(streamError));
            }
            throw streamError;
        }

        ctx.remainingBudget();
        flushSteps(stepRecorder, run.getId());
        if (business != null) {
            if (reachedEnd && business.complete != null && (finalAnswer == null || finalAnswer.isBlank())) {
                run.setFailureCode(AgentFailureCode.INVALID_FORMAT.name());
                return finishRun(run, AiAgentRun.STATUS_INVALID_OUTPUT, AgentFailureCode.INVALID_FORMAT.message());
            }
            if (!reachedEnd || finalAnswer == null || finalAnswer.isBlank()) {
                throw new BusinessException("业务 Agent 未返回完整结论");
            }
            String status = business.complete == null ? AiAgentRun.STATUS_SUCCEEDED
                    : business.complete.apply(run, finalAnswer, business.evidence());
            if (AiAgentRun.STATUS_WAITING_APPROVAL.equals(status)) {
                run.setStatus(status);
                return run;
            }
            if (AiAgentRun.STATUS_INVALID_OUTPUT.equals(status)) {
                return finishRun(run, status, run.getErrorMsg());
            }
            business.answer = finalAnswer;
            var finished = finishRun(run, AiAgentRun.STATUS_SUCCEEDED, null);
            if (AiAgentRun.STATUS_SUCCEEDED.equals(finished.getStatus())) {
                emitter.accept(new AgentEvents.AgentEvent(AgentEvents.Type.FINAL, null, "final", Map.of("runId", run.getId())));
            }
            return finished;
        }

        if (reachedEnd) {
            run.setFinalAnswer(finalAnswer);
            // 先提交最终回答和状态，再删除外层检查点。进程中断时仍可从 END 收尾。
            var finished = completeLegacyRun(run, AiAgentRun.STATUS_SUCCEEDED, lease);
            if (!AiAgentRun.STATUS_SUCCEEDED.equals(finished.getStatus())) return finished;
            emitter.accept(new AgentEvents.AgentEvent(AgentEvents.Type.FINAL, null, "final",
                    Map.of("runId", run.getId(), "answer", finalAnswer == null ? "" : finalAnswer)));
            // 正常完成：显式清理本线程检查点（替代被 releaseThread(false) 关闭的自动清理）
            try {
                saver.deleteThread(threadId);
            } catch (Exception e) {
                log.warn("清理完成 run 的检查点失败 runId={}: {}", run.getId(), e.getMessage());
            }
            return finished;
        }

        // 框架可能以正常收流表示动态中断。创建待办前还须核实审批节点。
        return pauseForApproval(run, config, saver, stepRecorder, lease, emitter, ctx, null);
    }

    /** 外层审批结论仅写入一次。后续重启从最新节点继续，不重新授予下一轮工具。 */
    private void prepareApprovalRecovery(CompiledGraph<AgentGraphState> app, RunnableConfig config,
                                         MysqlCheckpointSaver saver, AgentGraphContext ctx, boolean team,
                                         AgentApprovalQueue.Lease lease) {
        var checkpoint = saver.get(config).orElseThrow(() -> new BusinessException("审批恢复检查点不存在"));
        if (lease.todoId().toString().equals(checkpoint.getState().get(AgentGraphState.RESUMED_APPROVAL_ID))) return;
        if (!approvalNode(team).equals(checkpoint.getNextNodeId())) throw new BusinessException("审批恢复检查点已变化");
        var update = new HashMap<String, Object>();
        update.put(AgentGraphState.RESUMED_APPROVAL_ID, lease.todoId().toString());
        update.put(team ? AgentGraphState.EXPERT_APPROVAL : AgentGraphState.APPROVAL, lease.approved() ? "APPROVED" : "REJECTED");
        if (team) update.put(AgentGraphState.APPROVED_EXPERT_CHECKPOINTS,
                SupervisorTeamGraph.approvalTargets(ctx, new AgentGraphState(checkpoint.getState())));
        try {
            app.updateState(config, update);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("无法保存审批恢复点", e);
        }
    }

    private static String approvalNode(boolean team) {
        return team ? SupervisorTeamGraph.NODE_EXPERT_POOL : ConversationalAssistantGraph.NODE_APPROVAL;
    }

    private int lastSequence(Long runId) {
        var step = runStepMapper.selectOne(new LambdaQueryWrapper<AiAgentRunStep>().select(AiAgentRunStep::getSeq)
                .eq(AiAgentRunStep::getRunId, runId).orderByDesc(AiAgentRunStep::getSeq).last("LIMIT 1"));
        return step == null ? 0 : step.getSeq();
    }

    private AiAgentRun pauseForApproval(AiAgentRun run, RunnableConfig config, MysqlCheckpointSaver saver,
                                        StepRecorder recorder, AgentApprovalQueue.Lease lease,
                                        Consumer<AgentEvents.AgentEvent> emitter, AgentGraphContext ctx, String content) {
        // 线程中断也可能使迭代器提前结束。首次执行和恢复都必须有对应的审批检查点，
        // 避免把已执行的工具重新提审。团队图节流写入，须先刷入本轮进度。
        saver.flush(config);
        var checkpoint = saver.get(config)
                .filter(cp -> approvalNode(ctx.getTeam() != null).equals(cp.getNextNodeId()))
                .orElseThrow(() -> new BusinessException("找不到待确认的工具检查点"));
        if (content == null || ctx.getTeam() != null) {
            content = buildTodoContent(run.getId(), config, saver, recorder, ctx);
        }
        recorder.flush();
        AiAgentTodo todo = new AiAgentTodo();
        todo.setRunId(run.getId());
        // 只信任本轮已落库的中断检查点。旧待办、混合调用和从步骤回推的展示文本不能产生复用资格。
        String scope = ctx.getTeam() == null
                ? approvalScope(checkpoint.getState().get(AgentGraphState.DECISION), ctx.getToolRegistry()) : null;
        todo.setApprovalScope(scope);
        if (scope != null) {
            content = "首次审批。批准并查询成功后，同一发起人在本会话内使用同一 Agent 的该仓库工具时，"
                    + "即使查询参数不同也可直接调用。更换仓库或更新白名单后须重新审批。\n\n" + content;
        }
        todo.setTitle("Agent 工具调用确认（运行 #" + run.getId() + "）");
        todo.setContent(content);
        todo.setStatus(AiAgentTodo.STATUS_PENDING);
        if (lease == null) {
            lifecycle.pause(run, todo);
        } else {
            lease.complete(() -> {
                writeResumedRun(run, AiAgentRun.STATUS_WAITING_APPROVAL);
                todoMapper.insert(todo);
                return null;
            });
        }
        emitter.accept(new AgentEvents.AgentEvent(AgentEvents.Type.APPROVAL_REQUIRED, null,
                "approval", Map.of("runId", run.getId(), "todoId", todo.getId())));
        return run;
    }

    /** 审批复用只覆盖单独提审的一项工具，不把同批调用自动扩展到下一轮。 */
    private static String approvalScope(Object raw, ToolRegistry tools) {
        if (raw instanceof Map<?, ?> decision && decision.get("calls") instanceof List<?> calls && calls.size() == 1
                && calls.getFirst() instanceof Map<?, ?> call && call.get("tool") instanceof String name) {
            return tools.firstApprovalKey(name);
        }
        return null;
    }

    private AiAgentRun completeLegacyRun(AiAgentRun run, String status, AgentApprovalQueue.Lease lease) {
        return lease == null ? finishRun(run, status, null) : lease.complete(() -> writeResumedRun(run, status));
    }

    private AiAgentRun writeResumedRun(AiAgentRun run, String status) {
        run.setStatus(status);
        // 多轮审批再次挂起时尚未结束，保留空结束时间直到真正收尾。
        run.setEndTime(AiAgentRun.STATUS_WAITING_APPROVAL.equals(status) ? null : LocalDateTime.now());
        int updated = runMapper.update(null, new LambdaUpdateWrapper<AiAgentRun>().eq(AiAgentRun::getId, run.getId())
                .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_RUNNING).set(AiAgentRun::getStatus, status)
                .setSql("current_step = NULL")
                .set(AiAgentRun::getLastNode, run.getLastNode()).set(AiAgentRun::getFinalAnswer, run.getFinalAnswer())
                .set(AiAgentRun::getEndTime, run.getEndTime()));
        if (updated != 1) throw new AgentApprovalQueue.LeaseLost();
        return run;
    }

    /** 仅打印节点和工具的生命周期元数据。事件中的模型增量、提示词、工具参数和结果可能包含业务数据。 */
    private void logStep(long runId, AgentEvents.AgentEvent event, ToolRegistry activeTools) {
        var data = event.payload() == null ? Map.of() : event.payload();
        switch (event.type()) {
            case STEP_START -> log.info("Agent 节点开始 runId={} seq={} node={} model={}",
                    runId, data.get("seq"), event.node(), data.get("model"));
            case STEP_END -> log.info("Agent 节点结束 runId={} seq={} node={} status={} modelId={} durationMs={} firstDeltaMs={} tokensIn={} tokensOut={}",
                    runId, data.get("seq"), event.node(), data.get("status"), data.get("modelId"),
                    data.get("durationMs"), data.get("firstDeltaMs"), data.get("tokensIn"), data.get("tokensOut"));
            case TOOL_CALL, TOOL_RESULT -> log.info("Agent 工具调用 runId={} seq={} node={} tool={} event={} status={} durationMs={}",
                    runId, data.get("seq"), event.node(), activeTools.isAllowed(event.name(), null) ? event.name() : "UNKNOWN",
                    event.type(), data.get("status"), data.get("durationMs"));
            default -> { }
        }
    }

    /** 业务审计仅输出运行元数据和工具声明可持久化的摘要。 */
    private AgentEvents.AgentEvent businessAuditEvent(AgentEvents.AgentEvent event) {
        if (event.type() == AgentEvents.Type.THOUGHT || event.type() == AgentEvents.Type.REASONING) {
            return null;
        }
        Map<String, Object> safe = new LinkedHashMap<>();
        for (String key : List.of("seq", "status", "durationMs", "firstDeltaMs", "modelId", "tokensIn", "tokensOut", "calls", "runId", "risk", "failureCode")) {
            if (event.payload().containsKey(key)) {
                safe.put(key, event.payload().get(key));
            }
        }
        if (event.type() == AgentEvents.Type.TOOL_RESULT && event.payload().containsKey("output")) {
            safe.put("output", event.payload().get("output"));
        }
        return new AgentEvents.AgentEvent(event.type(), event.node(), event.name(), Map.copyOf(safe));
    }

    /** 图执行可能包装节点异常。审计只保留稳定分类，避免写入上游报文或业务输入。 */
    private AgentFailureCode businessFailureCode(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof BusinessException failure) {
                if (Integer.valueOf(504).equals(failure.getCode())) return AgentFailureCode.MODEL_TIMEOUT;
                if (Integer.valueOf(502).equals(failure.getCode())) return AgentFailureCode.MODEL_ERROR;
            }
        }
        return AgentFailureCode.EXECUTION_ERROR;
    }

    private boolean containsInterrupt(Throwable error) {
        return findInterrupt(error) != null;
    }

    /**
     * 提取中断原因（含待确认的工具调用明细）作为待办内容
     */
    private String extractInterruptReason(Throwable error) {
        org.bsc.langgraph4j.GraphInterruptException interrupt = findInterrupt(error);
        String reason = interrupt != null ? interrupt.getMessage() : null;
        return reason == null || reason.isBlank()
                ? "本轮工具调用需要人工确认。"
                : reason;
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

    private Map<String, Object> initialState(String input, List<String> images) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put(AgentGraphState.INPUT, input);
        state.put(AgentGraphState.IMAGES, images == null ? List.of() : images);
        state.put(AgentGraphState.STEPS, 0);
        state.put(AgentGraphState.TOOL_HISTORY, new java.util.ArrayList<>());
        return state;
    }

    /**
     * 为决策和调度模型构建同一用户、同一会话最近 N 次成功运行中可复用的问答摘要。
     * 仅筛选模型输入，保留用户可见的完整运行记录和审批凭据。
     * 定时任务等无会话场景（conversationId=null）不注入；查询失败静默跳过（不影响主流程）。
     */
    String buildConversationMemory(Long conversationId, Long userId) {
        if (conversationId == null || userId == null) {
            return null;
        }
        try {
            List<AiAgentRun> runs = runMapper.selectList(
                    new LambdaQueryWrapper<AiAgentRun>()
                            .eq(AiAgentRun::getConversationId, conversationId)
                            .eq(AiAgentRun::getUserId, userId)
                            .eq(AiAgentRun::getStatus, AiAgentRun.STATUS_SUCCEEDED)
                            .isNotNull(AiAgentRun::getFinalAnswer)
                            .orderByDesc(AiAgentRun::getId)
                            .last("LIMIT " + Math.max(1, agentProperties.getPrompt().getMemoryRuns())));
            if (runs.isEmpty()) {
                return null;
            }
            // 文档和 MCP 的问题、回答都可能包含已撤权的内容。首次审批只允许复用授权，
            // 后续查询仍须按本轮权限重新取证。按历史工具编码判断，以覆盖已撤销或换仓的工具。
            var ids = runs.stream().map(AiAgentRun::getId).filter(Objects::nonNull).toList();
            if (!ids.isEmpty()) {
                var sensitive = runStepMapper.selectList(new LambdaQueryWrapper<>(AiAgentRunStep.class)
                                .select(AiAgentRunStep::getRunId, AiAgentRunStep::getToolName)
                                .in(AiAgentRunStep::getRunId, ids).isNotNull(AiAgentRunStep::getToolName))
                        .stream().filter(step -> DocumentSearchTool.CODE.equals(step.getToolName())
                                || step.getToolName().startsWith("mcp_"))
                        .map(AiAgentRunStep::getRunId).collect(Collectors.toSet());
                // 使用过长期记忆或个人方法的回答也可能复述正文。即使退出或删除后也不能通过短期历史重新带入。
                var referenced = memories.referenced(ids, true);
                // 恢复运行可能引用原运行的文档步骤，不能因本轮未再次检索就将回答用于后续记忆。
                runs = runs.stream().filter(item -> !sensitive.contains(item.getId()) && !referenced.contains(item.getId()))
                        .filter(item -> item.getTeamId() == null || item.getRetryOfRunId() == null).toList();
                if (runs.isEmpty()) return null;
            }
            int perAnswerBudget = Math.max(200,
                    agentProperties.getPrompt().getMemoryBudget() / runs.size() - 200);
            StringBuilder sb = new StringBuilder();
            for (int i = runs.size() - 1; i >= 0; i--) { // 时间正序呈现
                AiAgentRun run = runs.get(i);
                sb.append("问：").append(truncate(run.getInputSummary(), 200)).append('\n');
                sb.append("答：").append(truncate(run.getFinalAnswer(), perAnswerBudget)).append("\n\n");
            }
            return sb.toString().trim();
        } catch (Exception e) {
            log.warn("多轮记忆加载失败 conversationId={}: {}", conversationId, e.getMessage());
            return null;
        }
    }

    private String truncate(String text, int limit) {
        if (text == null) {
            return "";
        }
        return text.length() > limit ? text.substring(0, limit) + "…" : text;
    }

    private AiAgentRun finishRun(AiAgentRun run, String status, String errorMsg) {
        String message = errorMsg == null ? null : errorMsg.substring(0, Math.min(errorMsg.length(), 500));
        return lifecycle.finish(run, status, message);
    }

    /**
     * 框架正常收流时从待审批的检查点还原明细。团队并行时最后一条决策可能属于另一名专家。
     * 只有独立对话允许从缓冲或落库的决策步骤恢复展示文本。
     */
    private String buildTodoContent(Long runId, RunnableConfig config, MysqlCheckpointSaver saver,
                                    StepRecorder stepRecorder, AgentGraphContext ctx) {
        var activeTools = ctx.getToolRegistry();
        if (ctx.getTeam() != null) {
            return saver.get(config).map(cp -> SupervisorTeamGraph.approvalDetails(ctx,
                    new AgentGraphState(cp.getState()), objectMapper))
                    .orElseThrow(() -> new BusinessException("未找到待确认的专家工具，已停止执行"));
        }
        var reason = saver.lastInterruptReason(config).filter(text -> !text.isBlank());
        if (reason.isPresent()) return reason.get();
        try {
            var checkpoint = saver.get(config);
            if (checkpoint.isPresent()) {
                String fromState = formatCalls(checkpoint.get().getState().get(AgentGraphState.DECISION), activeTools);
                if (fromState != null) {
                    return fromState;
                }
            }
        } catch (Exception e) {
            log.warn("从 checkpoint 提取待办明细失败 runId={}: {}", runId, e.getMessage());
        }
        // 缓冲优先（中断路径刚 flush 过则缓冲已空，转 DB）
        String decisionOutput = stepRecorder.latestDecisionOutput();
        String fromBuffer = formatDecisionOutput(decisionOutput, activeTools);
        if (fromBuffer != null) {
            return fromBuffer;
        }
        // 最可靠来源：中断前最近一次决策步骤的落库输出（含模型原始 JSON，SQL 可见）
        try {
            List<AiAgentRunStep> steps = runStepMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AiAgentRunStep>()
                            .eq(AiAgentRunStep::getRunId, runId)
                            .in(AiAgentRunStep::getNodeName, "decision", "expert_decide")
                            .orderByDesc(AiAgentRunStep::getId)
                            .last("LIMIT 1"));
            if (!steps.isEmpty()) {
                String modelOutput = objectMapper.readTree(steps.get(0).getStepOutput())
                        .path("output").asText("");
                String fromStep = formatCalls(parseDecisionJson(modelOutput), activeTools);
                if (fromStep != null) {
                    return fromStep;
                }
                if (!modelOutput.isBlank()) {
                    return "本轮工具调用需要人工确认。模型决策原文：\n" + modelOutput;
                }
            }
        } catch (Exception e) {
            log.warn("从决策步骤提取待办明细失败 runId={}: {}", runId, e.getMessage());
        }
        return "本轮工具调用需要人工确认。无法核对调用明细时，请驳回并重新发起。";
    }

    /**
     * 从决策对象（{"action":"tool","calls":[...]}）格式化调用明细；非工具决策返回 null
     */
    private String formatCalls(Object decisionObj, ToolRegistry activeTools) {
        if (!(decisionObj instanceof Map<?, ?> decision)) {
            return null;
        }
        if (!(decision.get("calls") instanceof List<?> calls) || calls.isEmpty()) {
            return null;
        }
        // 团队模式下 checkpoint 的 DECISION 可能是 Supervisor 的分派决策（agent/task 结构），
        // 并非待执行的工具调用（tool/args），不作为待办明细（交由决策步骤输出兜底）
        boolean anyToolCall = calls.stream()
                .filter(c -> c instanceof Map<?, ?>)
                .anyMatch(c -> ((Map<?, ?>) c).get("tool") != null);
        if (!anyToolCall) {
            return null;
        }
        StringBuilder sb = new StringBuilder("按工具审批策略，以下调用需要人工确认：\n");
        for (Object call : calls) {
            if (call instanceof Map<?, ?> c) {
                String name = String.valueOf(c.get("tool"));
                sb.append("工具: ").append(activeTools.approvalLabel(name));
                if (c.get("args") != null) {
                    sb.append("\n参数: ").append(name.startsWith("mcp_")
                            ? objectMapper.writeValueAsString(c.get("args")) : c.get("args"));
                }
                sb.append("\n\n");
            }
        }
        return sb.toString().trim();
    }

    /**
     * 解析模型输出的决策 JSON（截取首尾大括号），失败返回 null
     */
    private Object parseDecisionJson(String modelOutput) {
        if (modelOutput == null) {
            return null;
        }
        int start = modelOutput.indexOf('{');
        int end = modelOutput.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return objectMapper.readValue(modelOutput.substring(start, end + 1),
                    objectMapper.getTypeFactory().constructMapType(Map.class, String.class, Object.class));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 从步骤落库 JSON（{"output":"..."}）提取决策并格式化调用明细，失败返回 null
     */
    private String formatDecisionOutput(String stepOutputJson, ToolRegistry activeTools) {
        if (stepOutputJson == null || stepOutputJson.isBlank()) {
            return null;
        }
        try {
            String modelOutput = objectMapper.readTree(stepOutputJson).path("output").asText("");
            return formatCalls(parseDecisionJson(modelOutput), activeTools);
        } catch (Exception e) {
            return null;
        }
    }

}
