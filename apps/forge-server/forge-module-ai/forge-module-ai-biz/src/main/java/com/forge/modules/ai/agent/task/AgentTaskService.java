package com.forge.modules.ai.agent.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.api.BusinessAiEntryPolicy;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.AgentTaskFailure;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.entity.AiAgentTask;
import com.forge.modules.ai.mapper.AiAgentTaskMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 长任务的统一入队、执行、租约恢复和进度存储。 */
@Slf4j
@Service
public class AgentTaskService implements AgentTaskRuntime {
    private static final String QUEUED = "QUEUED";
    private static final String RUNNING = "RUNNING";
    private static final String FAILED = "FAILED";
    private static final String CANCELLED = "CANCELLED";
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final int LEASE_SECONDS = 90;
    private static final String WITHIN_DEADLINES = "deadline_time > CURRENT_TIMESTAMP"
            + " AND (step_deadline_time IS NULL OR step_deadline_time > CURRENT_TIMESTAMP)";
    private static final String DEADLINE_EXPIRED = "(deadline_time <= CURRENT_TIMESTAMP OR step_deadline_time <= CURRENT_TIMESTAMP)";
    private static final String CHECKPOINT_VERSION_FIELD = "_agentTaskCheckpointVersion";

    private final AiAgentTaskMapper tasks;
    private final Map<String, AgentTaskDefinition<?, ?, ?>> definitions;
    private final AgentTaskActor actor;
    private final TenantProperties tenants;
    private final ObjectMapper json;
    private final Executor executor;
    private final CostAdmission admission;
    private final ConcurrentMap<String, ActiveTask> active = new ConcurrentHashMap<>();
    private final BusinessAiEntryPolicy businessAi;

    public AgentTaskService(AiAgentTaskMapper tasks, List<AgentTaskDefinition<?, ?, ?>> definitions, AgentTaskActor actor,
                            TenantProperties tenants, ObjectMapper json, @Qualifier("agentTaskExecutor") Executor executor,
                            CostAdmission admission, BusinessAiEntryPolicy businessAi) {
        this.businessAi = businessAi;
        this.admission = admission;
        this.tasks = tasks;
        this.definitions = definitions.stream().collect(Collectors.toUnmodifiableMap(
                definition -> key(definition.code()), Function.identity()));
        this.actor = actor;
        this.tenants = tenants;
        this.json = json;
        this.executor = executor;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public <I> View submit(AgentTaskDefinition<I, ?, ?> definition, Submission<I> request) {
        if (definition(definition.code()) != definition) throw new BusinessException("后台任务类型未注册");
        var owner = owner();
        requireAccess(definition, request.scope());
        if (definition.businessEntry()) businessAi.requireEnabled();
        if (request.total() < 1 || request.input() == null || request.title() == null
                || request.title().isBlank() || request.title().length() > 100) {
            throw new BusinessException("后台任务参数无效");
        }

        var task = new AiAgentTask();
        task.setTenantId(owner.tenantId());
        task.setUserId(owner.userId());
        task.setTaskType(key(definition.code()));
        task.setScopeKey(key(request.scope()));
        task.setSubjectKey(key(request.subject()));
        task.setTitle(request.title());
        task.setTotalCount(request.total());
        task.setCompletedCount(0);
        task.setStatus(QUEUED);
        task.setStepInFlight(false);
        task.setMessage("等待开始");
        task.setActiveKey(activeGroup(definition, task));
        task.setInputJson(json.writeValueAsString(request.input()));
        task.setCreateTime(LocalDateTime.now());
        try {
            tasks.insert(task);
            // 新插入时检查，拒绝会回滚整个提交。并发重复发起仍可返回已存在的任务。
            admission.requireRoom(owner.tenantId());
            return view(task);
        } catch (DuplicateKeyException duplicate) {
            // 唯一键仲裁并发发起。锁定读可看到另一事务刚提交的活跃记录。
            var active = tasks.selectOne(owned(owner).eq(AiAgentTask::getTaskType, task.getTaskType())
                    .eq(AiAgentTask::getScopeKey, task.getScopeKey()).eq(AiAgentTask::getActiveKey, task.getActiveKey())
                    .last("FOR UPDATE"));
            if (active == null) throw new BusinessException(409, "任务状态已更新，请刷新后重试");
            // 并发分组只限制同时执行的工作数，等价请求才可以继承已冻结的输入。
            if (!task.getSubjectKey().equals(active.getSubjectKey()) || !task.getTotalCount().equals(active.getTotalCount())
                    || !sameInput(definition, request.input(), active.getInputJson())) {
                throw new BusinessException(409, "同一范围已有不同请求的任务，请等待完成后重新提交");
            }
            return view(active);
        }
    }

    /** 从已保存请求反解业务身份，兼容数据库对 JSON 属性顺序的不同处理。 */
    private <I> boolean sameInput(AgentTaskDefinition<I, ?, ?> definition, I input, String stored) {
        try {
            return json.valueToTree(definition.submissionIdentity(input))
                    .equals(json.valueToTree(definition.submissionIdentity(json.readValue(stored, definition.inputType()))));
        } catch (JacksonException unreadable) {
            return false;
        }
    }

    @Override
    public List<View> list(String type, String scope, String subject) {
        var owner = owner();
        requireAccess(definition(type), scope);
        var query = summaries(owner).eq(AiAgentTask::getTaskType, type).eq(AiAgentTask::getScopeKey, key(scope))
                .eq(subject != null, AiAgentTask::getSubjectKey, subject)
                .orderByDesc(AiAgentTask::getActiveKey).orderByDesc(AiAgentTask::getId).last("LIMIT 20");
        return tasks.selectList(query).stream().map(AgentTaskService::view).toList();
    }

    /** 从任务中心返回业务页时重新核验来源、归属及对象权限，不读取任务输入和结果正文。 */
    @Override
    public View get(Long id, String expectedType) {
        var task = tasks.selectOne(summaries(owner()).eq(AiAgentTask::getId, id).eq(AiAgentTask::getTaskType, key(expectedType)));
        if (task == null) throw new BusinessException(404, "任务不存在");
        requireAccess(definition(task.getTaskType()), task.getScopeKey());
        return view(task);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public View retry(Long id, String expectedType, String expectedScope) {
        // 锁定原记录，重复请求沿用同一队列项。唯一分组键阻止同时开启另一项同范围任务。
        var task = requireOwnedTask(id, expectedType, expectedScope, true);
        var definition = definition(task.getTaskType());
        requireAccess(definition, task.getScopeKey());
        if (definition.businessEntry()) businessAi.requireEnabled();
        if (QUEUED.equals(task.getStatus()) || RUNNING.equals(task.getStatus())) return view(task);
        if (!FAILED.equals(task.getStatus())) throw new BusinessException(409, "只有失败的任务可以重试");

        admission.requireRoom(task.getTenantId());
        int completed = task.getCheckpointJson() == null ? 0 : task.getCompletedCount();
        String message = completed == 0 && task.getCompletedCount() > 0 ? "旧任务未保留已完成内容，等待从头重试"
                : completed > 0 ? "已完成 " + completed + " 项，等待继续处理" : "等待重试";
        try {
            int updated = tasks.update(null, new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, id)
                    .eq(AiAgentTask::getStatus, FAILED).set(AiAgentTask::getStatus, QUEUED)
                    .set(AiAgentTask::getCompletedCount, completed).set(AiAgentTask::getMessage, message)
                    .set(AiAgentTask::getStepInFlight, false).set(AiAgentTask::getDeadlineTime, null)
                    .set(AiAgentTask::getStepDeadlineTime, null)
                    .setSql("heartbeat_time = NULL")
                    .set(AiAgentTask::getActiveKey, activeGroup(definition, task)).set(AiAgentTask::getRunId, null));
            if (updated != 1) throw new BusinessException(409, "任务状态已更新，请刷新后重试");
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "同一范围已有任务，请等待完成后重试");
        }
        task.setStatus(QUEUED);
        task.setCompletedCount(completed);
        task.setMessage(message);
        task.setRunId(null);
        return view(task);
    }

    /** 与领取、保存检查点和终态写入竞争同一行。撤销租约后，已发出的调用也无法再保存结果。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public View cancel(Long id) {
        var task = requireOwnedTask(id, null, null, true);
        requireAccess(definition(task.getTaskType()), task.getScopeKey());
        if (CANCELLED.equals(task.getStatus())) return view(task);
        int updated = tasks.update(null, new LambdaUpdateWrapper<AiAgentTask>()
                .eq(AiAgentTask::getId, id).eq(AiAgentTask::getTenantId, task.getTenantId())
                .in(AiAgentTask::getStatus, QUEUED, RUNNING)
                .set(AiAgentTask::getStatus, CANCELLED).set(AiAgentTask::getMessage, "已取消")
                .set(AiAgentTask::getActiveKey, null).set(AiAgentTask::getLeaseToken, null)
                .set(AiAgentTask::getLeaseExpireTime, null).set(AiAgentTask::getDeadlineTime, null)
                .set(AiAgentTask::getStepInFlight, false).set(AiAgentTask::getStepDeadlineTime, null));
        if (updated != 1) throw new BusinessException(409, "只有排队或执行中的任务可以取消");
        task.setStatus(CANCELLED);
        task.setMessage("已取消");
        return view(task);
    }

    @Override
    public Object result(Long id, String expectedType) {
        var task = requireOwnedTask(id, expectedType, null, false);
        var definition = definition(task.getTaskType());
        requireAccess(definition, task.getScopeKey());
        if (!SUCCEEDED.equals(task.getStatus())) throw new BusinessException(409, "任务尚未生成完整结果");
        return json.readValue(task.getResultJson(), definition.resultType());
    }

    /** 调度线程只投递定位符，执行池饱和时保持原任务状态供下轮领取。 */
    @Scheduled(fixedDelayString = "${forge.ai.agent.task-poll-ms:3000}", initialDelayString = "${forge.ai.agent.task-poll-ms:3000}")
    public void dispatch() {
        for (var task : tasks.findRunnable()) {
            try {
                executor.execute(() -> process(task.getId(), task.getTenantId()));
            } catch (RejectedExecutionException saturated) {
                return;
            }
        }
    }

    /** 独立扫尾硬超时，再给仍有预算的工作续租。超时收尾无需等待任务执行池。 */
    @Scheduled(fixedDelay = 10_000, scheduler = "agentLeaseScheduler")
    public void heartbeat() {
        for (var task : tasks.findTimedOut()) {
            try {
                if (AgentApprovalQueue.withTenant(task.getTenantId(), () -> failTimedOut(task))) {
                    var worker = active.get(task.getLeaseToken());
                    if (worker != null) worker.interrupt();
                }
            } catch (DataAccessException unavailable) {
                log.warn("后台任务超时状态写入失败 taskId={} errorType={}", task.getId(), unavailable.getClass().getSimpleName());
            }
        }
        active.forEach((token, task) -> {
            try {
                boolean owned = AgentApprovalQueue.withTenant(task.tenantId(), () -> {
                    if (tasks.update(null, leased(task.id(), task.tenantId(), token)
                            .setSql("heartbeat_time = CURRENT_TIMESTAMP").setSql(renewLease())) == 1) return true;
                    // 部分驱动只返回改动行数。复核令牌，避免同一秒续租被误判为失效。
                    return tasks.exists(new LambdaQueryWrapper<AiAgentTask>().eq(AiAgentTask::getId, task.id())
                            .eq(AiAgentTask::getTenantId, task.tenantId()).eq(AiAgentTask::getStatus, RUNNING)
                            .eq(AiAgentTask::getLeaseToken, token).apply("lease_expire_time > CURRENT_TIMESTAMP").apply(WITHIN_DEADLINES));
                });
                if (!owned) task.interrupt();
            } catch (DataAccessException unavailable) {
                log.warn("后台任务续租失败 taskId={} errorType={}", task.id(), unavailable.getClass().getSimpleName());
            }
        });
    }

    /** 超时只围栏当前租约，保留检查点及结果未知提示，旧线程的迟到结果不能覆盖。 */
    private boolean failTimedOut(AiAgentTask task) {
        return tasks.update(null, new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, task.getId())
                .eq(AiAgentTask::getTenantId, task.getTenantId()).eq(AiAgentTask::getLeaseToken, task.getLeaseToken())
                .eq(AiAgentTask::getStatus, RUNNING).apply(DEADLINE_EXPIRED)
                .set(AiAgentTask::getStatus, FAILED).set(AiAgentTask::getMessage, "任务超时，已保留进度，请确认后手动重试")
                .set(AiAgentTask::getActiveKey, null).set(AiAgentTask::getLeaseToken, null).set(AiAgentTask::getLeaseExpireTime, null)) == 1;
    }

    private void process(Long id, Long tenantId) {
        TenantContextHolder.setTenantId(tenantId);
        TenantContextHolder.setIgnore(false);
        String token = UUID.randomUUID().toString();
        var worker = new ActiveTask(id, tenantId);
        try {
            var pending = tasks.selectById(id);
            if (pending == null) return;
            var handler = definitions.get(pending.getTaskType());
            // 已下线的类型仍须领取并明确失败，避免永久占用分组。
            int timeout = handler == null ? LEASE_SECONDS : Math.max(1, handler.timeoutSeconds());
            if (!claim(id, tenantId, token, timeout)) return;
            active.put(token, worker);
            var claimed = tasks.selectById(id);
            if (claimed != null && token.equals(claimed.getLeaseToken())) execute(claimed, token);
        } catch (CancellationException stale) {
            // 租约已失效，当前执行者停止，本次结果不得落库。
        } catch (RuntimeException e) {
            // 持久化异常保留最近检查点，由其他执行者在租约到期后恢复。
            log.warn("后台任务暂未执行完毕 taskId={} errorType={}", id, e.getClass().getSimpleName());
        } finally {
            worker.finished();
            active.remove(token);
            SecurityContextHolder.clearContext();
            UserContext.clear();
            TenantContextHolder.clear();
        }
    }

    private boolean claim(Long id, Long tenantId, String token, int timeout) {
        // 步骤发出和保存之间失去执行者，结果无法核验。保留上一个检查点，由发起人显式重试。
        var unknown = new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, id)
                .eq(AiAgentTask::getTenantId, tenantId).eq(AiAgentTask::getStatus, RUNNING)
                .and(step -> step.eq(AiAgentTask::getStepInFlight, true).or().isNull(AiAgentTask::getStepInFlight))
                .apply("lease_expire_time <= CURRENT_TIMESTAMP")
                .set(AiAgentTask::getStatus, FAILED).set(AiAgentTask::getMessage, "上一步结果无法确认，已保留进度，请手动重试")
                .set(AiAgentTask::getActiveKey, null).set(AiAgentTask::getLeaseToken, null).set(AiAgentTask::getLeaseExpireTime, null);
        if (tasks.update(null, unknown) == 1) return false;

        var update = new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, id).eq(AiAgentTask::getTenantId, tenantId)
                .and(state -> state.eq(AiAgentTask::getStatus, QUEUED).or(old -> old
                        .eq(AiAgentTask::getStatus, RUNNING).eq(AiAgentTask::getStepInFlight, false)
                        .apply("lease_expire_time <= CURRENT_TIMESTAMP")
                        .apply("(deadline_time IS NULL OR deadline_time > CURRENT_TIMESTAMP)")))
                .set(AiAgentTask::getStatus, RUNNING).set(AiAgentTask::getLeaseToken, token)
                .set(AiAgentTask::getStepInFlight, false).set(AiAgentTask::getStepDeadlineTime, null)
                .setSql("heartbeat_time = NULL")
                .setSql("deadline_time = COALESCE(deadline_time, TIMESTAMPADD(SECOND, {0}, CURRENT_TIMESTAMP))", timeout)
                .setSql(renewLease());
        return tasks.update(null, update) == 1;
    }

    private void execute(AiAgentTask task, String token) {
        try {
            actor.restore(task.getUserId(), task.getTenantId());
            var handler = definition(task.getTaskType());
            requireAccess(handler, task.getScopeKey());
            var result = TaskRunLink.execute(task, () -> executeTyped(handler, task, token));
            finish(task, token, SUCCEEDED, "已完成，可以查看结果", null, json.writeValueAsString(Objects.requireNonNull(result)));
        } catch (CancellationException | DataAccessException recoverable) {
            throw recoverable;
        } catch (AgentTaskFailure failed) {
            finish(task, token, FAILED, failed.getMessage(), failed.runId(), null);
        } catch (BusinessException denied) {
            finish(task, token, FAILED, "业务资源或权限已变更，任务执行失败", null, null);
        } catch (RuntimeException unexpected) {
            log.warn("后台任务执行失败 taskId={} errorType={}", task.getId(), unexpected.getClass().getSimpleName());
            finish(task, token, FAILED, "任务执行失败，可以重试", null, null);
        }
    }

    private <I, C, R> R executeTyped(AgentTaskDefinition<I, C, R> handler, AiAgentTask task, String token) {
        var input = json.readValue(task.getInputJson(), handler.inputType());
        C saved = restoreCheckpoint(handler, task.getCheckpointJson());
        return handler.execute(input, new AgentTaskDefinition.Context<>() {
            private C checkpoint = saved;
            @Override public Long userId() { return task.getUserId(); }
            @Override public Long tenantId() { return task.getTenantId(); }
            @Override public int completed() { return task.getCompletedCount(); }
            @Override public C checkpoint() { return checkpoint; }

            @Override
            public void progress(String message) {
                updateLeased(leased(task, token).set(AiAgentTask::getMessage, displayMessage(message))
                        .set(AiAgentTask::getStepInFlight, true)
                        .setSql("step_deadline_time = COALESCE(step_deadline_time, TIMESTAMPADD(SECOND, {0}, CURRENT_TIMESTAMP))",
                                Math.max(1, handler.stepTimeoutSeconds())).setSql(renewLease()));
            }

            @Override
            public void save(int completed, C value) {
                if (completed < completed() || completed > task.getTotalCount() || value == null) {
                    throw new IllegalArgumentException("后台任务检查点无效");
                }
                updateLeased(leased(task, token).set(AiAgentTask::getCompletedCount, completed)
                        .set(AiAgentTask::getCheckpointJson, encodeCheckpoint(handler, value))
                        .set(AiAgentTask::getStepInFlight, false).set(AiAgentTask::getStepDeadlineTime, null).setSql(renewLease()));
                task.setCompletedCount(completed);
                checkpoint = value;
            }
        });
    }

    /** 原始 JSON 仍按版本 1 读取，业务升级可以在重试前转换旧快照。 */
    private <C> C restoreCheckpoint(AgentTaskDefinition<?, C, ?> handler, String stored) {
        if (stored == null) return null;
        var value = json.readTree(stored);
        var version = value.get(CHECKPOINT_VERSION_FIELD);
        return handler.restoreCheckpoint(version == null ? 1 : version.asInt(),
                version == null ? stored : value.path("data").toString(), data -> json.readValue(data, handler.checkpointType()));
    }

    private <C> String encodeCheckpoint(AgentTaskDefinition<?, C, ?> handler, C value) {
        int version = handler.checkpointVersion();
        return version == 1 ? json.writeValueAsString(value)
                : json.writeValueAsString(Map.of(CHECKPOINT_VERSION_FIELD, version, "data", value));
    }

    /** 成功一次写入结果并清空检查点。失败保留检查点，供同一任务重新排队。 */
    private void finish(AiAgentTask task, String token, String status, String message, Long runId, String result) {
        boolean succeeded = SUCCEEDED.equals(status);
        updateLeased(leased(task, token).set(AiAgentTask::getStatus, status).set(AiAgentTask::getMessage, displayMessage(message))
                .set(succeeded, AiAgentTask::getCompletedCount, task.getTotalCount())
                .set(succeeded, AiAgentTask::getCheckpointJson, null).set(AiAgentTask::getResultJson, result)
                .set(AiAgentTask::getRunId, runId).set(AiAgentTask::getActiveKey, null)
                .set(AiAgentTask::getStepInFlight, false)
                .set(AiAgentTask::getLeaseToken, null).set(AiAgentTask::getLeaseExpireTime, null));
    }

    private static LambdaUpdateWrapper<AiAgentTask> leased(AiAgentTask task, String token) {
        return leased(task.getId(), task.getTenantId(), token);
    }

    private static LambdaUpdateWrapper<AiAgentTask> leased(Long id, Long tenantId, String token) {
        return new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, id)
                .eq(AiAgentTask::getTenantId, tenantId).eq(AiAgentTask::getStatus, RUNNING)
                .eq(AiAgentTask::getLeaseToken, token).apply("lease_expire_time > CURRENT_TIMESTAMP").apply(WITHIN_DEADLINES);
    }

    private void updateLeased(LambdaUpdateWrapper<AiAgentTask> update) {
        if (tasks.update(null, update) != 1) throw new CancellationException();
    }

    private AiAgentTask requireOwnedTask(Long id, String type, String scope, boolean lock) {
        var query = owned(owner()).eq(AiAgentTask::getId, id).eq(type != null, AiAgentTask::getTaskType, type)
                .eq(scope != null, AiAgentTask::getScopeKey, scope).last(lock, "FOR UPDATE");
        var task = tasks.selectOne(query);
        if (task == null) throw new BusinessException(404, "任务不存在");
        return task;
    }

    private static void requireAccess(AgentTaskDefinition<?, ?, ?> definition, String scope) {
        var permissions = definition.permissions(key(scope));
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet()).containsAll(permissions)) {
            throw new BusinessException(403, "缺少该后台任务的业务权限");
        }
        definition.authorize(scope);
    }

    private AgentTaskDefinition<?, ?, ?> definition(String code) {
        var handler = definitions.get(code);
        if (handler == null) throw new BusinessException(404, "后台任务类型不可用");
        return handler;
    }

    private Owner owner() {
        Long userId = UserContext.getCurrentUserId();
        Long tenantId = TenantContextHolder.getTenantId();
        if (userId == null || TenantContextHolder.isIgnore() || (tenantId == null && Boolean.TRUE.equals(tenants.getEnable()))) {
            throw new BusinessException(403, "缺少有效的后台任务授权");
        }
        return new Owner(userId, tenantId == null ? 1L : tenantId);
    }

    private static LambdaQueryWrapper<AiAgentTask> owned(Owner owner) {
        return new LambdaQueryWrapper<AiAgentTask>().eq(AiAgentTask::getTenantId, owner.tenantId())
                .eq(AiAgentTask::getUserId, owner.userId());
    }

    /** 近期列表和精确定位均只返回进度与标识，长结果、输入和检查点不在此查询。 */
    private static LambdaQueryWrapper<AiAgentTask> summaries(Owner owner) {
        return owned(owner).select(AiAgentTask::getId, AiAgentTask::getTaskType, AiAgentTask::getScopeKey, AiAgentTask::getSubjectKey,
                AiAgentTask::getTitle, AiAgentTask::getStatus, AiAgentTask::getCompletedCount, AiAgentTask::getTotalCount,
                AiAgentTask::getMessage, AiAgentTask::getRunId, AiAgentTask::getCreateTime);
    }

    private static View view(AiAgentTask task) {
        return new View(task.getId(), task.getTaskType(), task.getScopeKey(), task.getSubjectKey(), task.getTitle(),
                task.getStatus(), task.getCompletedCount(), task.getTotalCount(), task.getMessage(), task.getRunId(), task.getCreateTime());
    }

    private static String activeGroup(AgentTaskDefinition<?, ?, ?> handler, AiAgentTask task) {
        return key(handler.activeGroup(task.getScopeKey(), task.getSubjectKey()));
    }

    private static String key(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9_.:-]{1,80}")) throw new BusinessException("后台任务范围无效");
        return value;
    }

    private static String displayMessage(String message) {
        return message == null ? "任务状态已更新" : message.substring(0, Math.min(message.length(), 255));
    }

    private static String renewLease() {
        return "lease_expire_time = TIMESTAMPADD(SECOND, " + LEASE_SECONDS + ", CURRENT_TIMESTAMP)";
    }

    /** 中断只发给当前任务线程，避免工作池复用线程后误中断下一项任务。 */
    private static final class ActiveTask {
        private final Long id;
        private final Long tenantId;
        private Thread worker = Thread.currentThread();

        private ActiveTask(Long id, Long tenantId) {
            this.id = id;
            this.tenantId = tenantId;
        }

        private Long id() { return id; }
        private Long tenantId() { return tenantId; }

        private synchronized void interrupt() {
            if (worker != null) worker.interrupt();
        }

        private synchronized void finished() { worker = null; }
    }

    /** 查询和处理任务的当前租户及发起人。 */
    private record Owner(Long userId, Long tenantId) {}
}
