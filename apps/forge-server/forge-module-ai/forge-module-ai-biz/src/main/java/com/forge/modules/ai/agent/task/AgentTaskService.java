package com.forge.modules.ai.agent.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.AgentTaskFailure;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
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
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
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
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final int LEASE_SECONDS = 90;

    private final AiAgentTaskMapper tasks;
    private final Map<String, AgentTaskDefinition<?, ?, ?>> definitions;
    private final AgentTaskActor actor;
    private final TenantProperties tenants;
    private final ObjectMapper json;
    private final Executor executor;
    private final Map<String, ActiveTask> active = new ConcurrentHashMap<>();

    public AgentTaskService(AiAgentTaskMapper tasks, List<AgentTaskDefinition<?, ?, ?>> definitions, AgentTaskActor actor,
                            TenantProperties tenants, ObjectMapper json, @Qualifier("agentTaskExecutor") Executor executor) {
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
            return view(task);
        } catch (DuplicateKeyException duplicate) {
            // 唯一键仲裁并发发起。锁定读可看到另一事务刚提交的活跃记录。
            var active = tasks.selectOne(owned(owner).eq(AiAgentTask::getTaskType, task.getTaskType())
                    .eq(AiAgentTask::getScopeKey, task.getScopeKey()).eq(AiAgentTask::getActiveKey, task.getActiveKey())
                    .last("FOR UPDATE"));
            if (active == null) throw new BusinessException(409, "任务状态已更新，请刷新后重试");
            return view(active);
        }
    }

    @Override
    public List<View> list(String type, String scope, String subject) {
        var owner = owner();
        requireAccess(definition(type), scope);
        // 列表只返回进度与标识，长结果及检查点按需读取。
        var query = owned(owner).eq(AiAgentTask::getTaskType, type).eq(AiAgentTask::getScopeKey, key(scope))
                .eq(subject != null, AiAgentTask::getSubjectKey, subject)
                .select(AiAgentTask::getId, AiAgentTask::getTaskType, AiAgentTask::getScopeKey, AiAgentTask::getSubjectKey,
                        AiAgentTask::getTitle, AiAgentTask::getStatus, AiAgentTask::getCompletedCount, AiAgentTask::getTotalCount,
                        AiAgentTask::getMessage, AiAgentTask::getRunId, AiAgentTask::getCreateTime)
                .orderByDesc(AiAgentTask::getActiveKey).orderByDesc(AiAgentTask::getId).last("LIMIT 20");
        return tasks.selectList(query).stream().map(AgentTaskService::view).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public View retry(Long id, String expectedType, String expectedScope) {
        // 锁定原记录，重复请求沿用同一队列项。唯一分组键阻止同时开启另一项同范围任务。
        var task = requireOwnedTask(id, expectedType, expectedScope, true);
        var definition = definition(task.getTaskType());
        requireAccess(definition, task.getScopeKey());
        if (QUEUED.equals(task.getStatus()) || RUNNING.equals(task.getStatus())) return view(task);
        if (!FAILED.equals(task.getStatus())) throw new BusinessException(409, "只有失败的任务可以重试");

        int completed = task.getCheckpointJson() == null ? 0 : task.getCompletedCount();
        String message = completed == 0 && task.getCompletedCount() > 0 ? "旧任务未保留已完成内容，等待从头重试"
                : completed > 0 ? "已完成 " + completed + " 项，等待继续处理" : "等待重试";
        try {
            int updated = tasks.update(null, new LambdaUpdateWrapper<AiAgentTask>().eq(AiAgentTask::getId, id)
                    .eq(AiAgentTask::getStatus, FAILED).set(AiAgentTask::getStatus, QUEUED)
                    .set(AiAgentTask::getCompletedCount, completed).set(AiAgentTask::getMessage, message)
                    .set(AiAgentTask::getStepInFlight, false)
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

    /** 活跃工作独立续租。只更新当前令牌，已过期的租约不能复活。 */
    @Scheduled(fixedDelay = 10_000, scheduler = "agentLeaseScheduler")
    public void heartbeat() {
        active.forEach((token, task) -> {
            try {
                AgentApprovalQueue.withTenant(task.tenantId(), () -> tasks.update(null,
                        leased(task.id(), task.tenantId(), token).setSql(renewLease())));
            } catch (DataAccessException unavailable) {
                log.warn("后台任务续租失败 taskId={} errorType={}", task.id(), unavailable.getClass().getSimpleName());
            }
        });
    }

    private void process(Long id, Long tenantId) {
        TenantContextHolder.setTenantId(tenantId);
        TenantContextHolder.setIgnore(false);
        String token = UUID.randomUUID().toString();
        try {
            if (!claim(id, tenantId, token)) return;
            active.put(token, new ActiveTask(id, tenantId));
            execute(tasks.selectById(id), token);
        } catch (CancellationException stale) {
            // 租约已失效，当前执行者停止，本次结果不得落库。
        } catch (RuntimeException e) {
            // 持久化异常保留最近检查点，由其他执行者在租约到期后恢复。
            log.warn("后台任务暂未执行完毕 taskId={} errorType={}", id, e.getClass().getSimpleName());
        } finally {
            active.remove(token);
            SecurityContextHolder.clearContext();
            UserContext.clear();
            TenantContextHolder.clear();
        }
    }

    private boolean claim(Long id, Long tenantId, String token) {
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
                        .apply("lease_expire_time <= CURRENT_TIMESTAMP")))
                .set(AiAgentTask::getStatus, RUNNING).set(AiAgentTask::getLeaseToken, token)
                .set(AiAgentTask::getStepInFlight, false)
                .setSql(renewLease());
        return tasks.update(null, update) == 1;
    }

    private void execute(AiAgentTask task, String token) {
        try {
            actor.restore(task.getUserId(), task.getTenantId());
            var handler = definition(task.getTaskType());
            requireAccess(handler, task.getScopeKey());
            var result = executeTyped(handler, task, token);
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
        C saved = task.getCheckpointJson() == null ? null : json.readValue(task.getCheckpointJson(), handler.checkpointType());
        return handler.execute(input, new AgentTaskDefinition.Context<>() {
            private C checkpoint = saved;
            @Override public Long userId() { return task.getUserId(); }
            @Override public Long tenantId() { return task.getTenantId(); }
            @Override public int completed() { return task.getCompletedCount(); }
            @Override public C checkpoint() { return checkpoint; }

            @Override
            public void progress(String message) {
                updateLeased(leased(task, token).set(AiAgentTask::getMessage, displayMessage(message))
                        .set(AiAgentTask::getStepInFlight, true).setSql(renewLease()));
            }

            @Override
            public void save(int completed, C value) {
                if (completed < completed() || completed > task.getTotalCount() || value == null) {
                    throw new IllegalArgumentException("后台任务检查点无效");
                }
                updateLeased(leased(task, token).set(AiAgentTask::getCompletedCount, completed)
                        .set(AiAgentTask::getCheckpointJson, json.writeValueAsString(value))
                        .set(AiAgentTask::getStepInFlight, false).setSql(renewLease()));
                task.setCompletedCount(completed);
                checkpoint = value;
            }
        });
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
                .eq(AiAgentTask::getLeaseToken, token).apply("lease_expire_time > CURRENT_TIMESTAMP");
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

    private record ActiveTask(Long id, Long tenantId) {}

    /** 查询和处理任务的当前租户及发起人。 */
    private record Owner(Long userId, Long tenantId) {}
}
