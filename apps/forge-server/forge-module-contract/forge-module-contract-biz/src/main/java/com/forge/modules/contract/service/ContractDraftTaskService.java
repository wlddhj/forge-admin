package com.forge.modules.contract.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.contract.dto.TemplateDtos.AiDraftTaskResponse;
import com.forge.modules.contract.dto.TemplateDtos.DraftPreview;
import com.forge.modules.contract.entity.CtTemplateDraftTask;
import com.forge.modules.contract.framework.ai.ContractLongDraftService;
import com.forge.modules.contract.framework.ai.ContractLongDraftService.Checkpoint;
import com.forge.modules.contract.framework.ai.ContractLongDraftService.IncompleteDraft;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Brief;
import com.forge.modules.contract.mapper.CtTemplateDraftTaskMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** 持久化合同长稿任务，按租户和发起人查询，使用租约协调后台执行。 */
@Slf4j
@Service
public class ContractDraftTaskService {
    private static final String QUEUED = "QUEUED";
    private static final String RUNNING = "RUNNING";
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final String FAILED = "FAILED";
    // 单轮 Agent 最多 55 秒。每次模型调用及检查点刷新租约，超时后其他实例可以接手。
    private static final long LEASE_SECONDS = 90;

    private final CtTemplateDraftTaskMapper tasks;
    private final ContractLongDraftService longDraft;
    private final ContractTemplateDraftAgent agent;
    private final TenantProperties tenants;
    private final ObjectMapper json;
    private final Executor executor;

    /** 调度与原分章起草共享有界执行池，满载的任务保留待执行状态。 */
    public ContractDraftTaskService(CtTemplateDraftTaskMapper tasks, ContractLongDraftService longDraft,
                                    ContractTemplateDraftAgent agent, TenantProperties tenants, ObjectMapper json,
                                    @Qualifier("contractDraftExecutor") Executor executor) {
        this.tasks = tasks;
        this.longDraft = longDraft;
        this.agent = agent;
        this.tenants = tenants;
        this.json = json;
        this.executor = executor;
    }

    /** 在调用方核对模板或分类后提交，重复提交返回该范围已有的待执行或运行中任务。 */
    @Transactional(rollbackFor = Exception.class)
    public AiDraftTaskResponse submit(Brief brief, int chapterCount, Long templateId) {
        var owner = currentOwner();
        var task = new CtTemplateDraftTask();
        task.setTenantId(owner.tenantId());
        task.setUserId(owner.userId());
        task.setTemplateId(templateId);
        task.setCategoryId(brief.categoryId());
        task.setCategoryName(brief.categoryName());
        task.setTemplateName(brief.templateName());
        task.setRequirements(brief.requirements());
        task.setChapterCount(chapterCount);
        task.setCompletedChapters(0);
        task.setStatus(QUEUED);
        task.setMessage("等待开始起草");
        task.setCreateTime(LocalDateTime.now());
        String activeKey = activeKey(task);
        task.setActiveKey(activeKey);
        try {
            tasks.insert(task);
            return response(task);
        } catch (DuplicateKeyException duplicate) {
            // 唯一键仲裁并行提交，锁定读避免事务快照看不到刚提交的任务。
            var active = tasks.selectOne(owned(owner).eq(CtTemplateDraftTask::getActiveKey, activeKey).last("FOR UPDATE"));
            if (active == null) throw new BusinessException(409, "起草任务状态刚更新，请刷新后重试");
            return response(active);
        }
    }

    /** 查询发起人最近的任务。现有模板按模板查询，新模板可按分类过滤。 */
    public List<AiDraftTaskResponse> list(Long templateId, Long categoryId) {
        var query = owned(currentOwner());
        if (templateId != null) {
            query.eq(CtTemplateDraftTask::getTemplateId, templateId);
        } else {
            query.isNull(CtTemplateDraftTask::getTemplateId)
                    .eq(categoryId != null, CtTemplateDraftTask::getCategoryId, categoryId);
        }
        // 优先展示仍在进行的任务，列表查询只读取进度字段，不带长稿和检查点。
        query.select(CtTemplateDraftTask::getId, CtTemplateDraftTask::getTemplateId, CtTemplateDraftTask::getCategoryId,
                CtTemplateDraftTask::getTemplateName, CtTemplateDraftTask::getCategoryName, CtTemplateDraftTask::getStatus,
                CtTemplateDraftTask::getCompletedChapters, CtTemplateDraftTask::getChapterCount, CtTemplateDraftTask::getMessage,
                CtTemplateDraftTask::getRunId, CtTemplateDraftTask::getCreateTime)
                .orderByDesc(CtTemplateDraftTask::getActiveKey).orderByDesc(CtTemplateDraftTask::getId).last("LIMIT 20");
        return tasks.selectList(query).stream().map(ContractDraftTaskService::response).toList();
    }

    /** 读取发起人已完成的长稿，预览读取不会保存模板版本。 */
    public DraftPreview preview(Long taskId) {
        var task = requireOwnedTask(taskId, owned(currentOwner()));
        if (!SUCCEEDED.equals(task.getStatus())) throw new BusinessException(409, "合同初稿尚未生成完成");
        return json.readValue(task.getDraftJson(), DraftPreview.class);
    }

    /** 重试本人在指定模板上的失败任务。模板 ID 为空时只允许重试新模板任务，原任务 ID 保持不变。 */
    @Transactional(rollbackFor = Exception.class)
    public AiDraftTaskResponse retry(Long taskId, Long templateId) {
        // 锁定归属和状态，同一任务的重复请求只会重新入队一次。
        var query = owned(currentOwner()).isNull(templateId == null, CtTemplateDraftTask::getTemplateId)
                .eq(templateId != null, CtTemplateDraftTask::getTemplateId, templateId).last("FOR UPDATE");
        var task = requireOwnedTask(taskId, query);
        if (QUEUED.equals(task.getStatus()) || RUNNING.equals(task.getStatus())) return response(task);
        if (!FAILED.equals(task.getStatus())) throw new BusinessException(409, "只有失败的分章起草任务可以重试");

        int completed = task.getCheckpointJson() == null ? 0 : task.getCompletedChapters();
        String message = retryMessage(task, completed);
        var update = new LambdaUpdateWrapper<CtTemplateDraftTask>().eq(CtTemplateDraftTask::getId, taskId)
                .eq(CtTemplateDraftTask::getStatus, FAILED).set(CtTemplateDraftTask::getStatus, QUEUED)
                .set(CtTemplateDraftTask::getCompletedChapters, completed).set(CtTemplateDraftTask::getMessage, message)
                .set(CtTemplateDraftTask::getRunId, null).set(CtTemplateDraftTask::getActiveKey, activeKey(task));
        try {
            // 与新建提交共用唯一键，同一模板或分类已有任务时保留原失败任务和检查点。
            if (tasks.update(null, update) != 1) throw new BusinessException(409, "起草任务状态已更新，请刷新后重试");
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "同一模板或分类已有起草任务，请等待完成后重试");
        }
        task.setStatus(QUEUED);
        task.setCompletedChapters(completed);
        task.setMessage(message);
        task.setRunId(null);
        return response(task);
    }

    private static String retryMessage(CtTemplateDraftTask task, int completed) {
        // 兼容旧版本落库的失败任务。缺少检查点时只能重新生成目录和正文。
        if (task.getCheckpointJson() == null) {
            return task.getCompletedChapters() > 0 ? "旧任务的章节内容未保留，等待从目录重新起草" : "等待重新起草目录";
        }
        return completed == task.getChapterCount() ? "等待重新合并初稿" : "等待从第 " + (completed + 1) + " 章继续起草";
    }

    private static String activeKey(CtTemplateDraftTask task) {
        return task.getTemplateId() == null ? "CATEGORY:" + task.getCategoryId() : "TEMPLATE:" + task.getTemplateId();
    }

    /** 调度器领取新任务或失去执行者的任务。触发器本身不等待模型返回。 */
    @Scheduled(fixedDelayString = "${forge.contract.draft-poll-ms:3000}", initialDelayString = "${forge.contract.draft-poll-ms:3000}")
    public void dispatch() {
        for (var task : tasks.findRunnable()) {
            try {
                executor.execute(() -> execute(task.getId(), task.getTenantId()));
            } catch (RejectedExecutionException saturated) {
                return;
            }
        }
    }

    private void execute(Long id, Long tenantId) {
        TenantContextHolder.setTenantId(tenantId);
        TenantContextHolder.setIgnore(false);
        String token = UUID.randomUUID().toString();
        try {
            if (!claim(id, tenantId, token)) return;
            var task = tasks.selectById(id);
            var user = new UserContext();
            user.setUserId(task.getUserId());
            user.setTenantId(tenantId);
            UserContext.set(user);
            generate(task, token);
        } catch (RuntimeException e) {
            // 数据库失联或进程终止时由后续调度在租约过期后重新领取。
            log.warn("合同起草任务暂未执行完毕 taskId={} errorType={}", id, e.getClass().getSimpleName());
        } finally {
            UserContext.clear();
            TenantContextHolder.clear();
        }
    }

    private boolean claim(Long id, Long tenantId, String token) {
        var update = new LambdaUpdateWrapper<CtTemplateDraftTask>().eq(CtTemplateDraftTask::getId, id)
                .eq(CtTemplateDraftTask::getTenantId, tenantId)
                .and(status -> status.eq(CtTemplateDraftTask::getStatus, QUEUED).or(running -> running
                        .eq(CtTemplateDraftTask::getStatus, RUNNING).apply("lease_expire_time <= CURRENT_TIMESTAMP")))
                .set(CtTemplateDraftTask::getStatus, RUNNING).set(CtTemplateDraftTask::getLeaseToken, token)
                .set(CtTemplateDraftTask::getLeaseExpireTime, nextLease());
        return tasks.update(null, update) == 1;
    }

    private void generate(CtTemplateDraftTask task, String token) {
        Long id = task.getId();
        var brief = new Brief(task.getCategoryId(), task.getCategoryName(), task.getRequirements(), task.getTemplateName());
        var scope = agent.spec().scope(task.getUserId(), task.getTenantId(), Long.toString(brief.categoryId()));
        try {
            var checkpoint = task.getCheckpointJson() == null ? null : json.readValue(task.getCheckpointJson(), Checkpoint.class);
            var draft = longDraft.generate(brief, task.getChapterCount(), scope, checkpoint, progress -> {
                updateLeased(id, leased(id, token).set(CtTemplateDraftTask::getMessage, progress.message())
                        .set(CtTemplateDraftTask::getLeaseExpireTime, nextLease()));
            }, saved -> {
                int count = saved.chapters().size();
                updateLeased(id, leased(id, token).set(CtTemplateDraftTask::getCheckpointJson, json.writeValueAsString(saved))
                        .set(CtTemplateDraftTask::getCompletedChapters, count).set(CtTemplateDraftTask::getLeaseExpireTime, nextLease()));
                task.setCompletedChapters(count);
            });
            finish(id, token, SUCCEEDED, "初稿已生成，可以预览", task.getChapterCount(), null, json.writeValueAsString(draft));
        } catch (CancellationException stale) {
            // 已失去租约，保留新执行者维护的进度。
        } catch (DataAccessException unavailable) {
            // 持久化故障保留最近一次检查点，等待租约过期后恢复任务。
            throw unavailable;
        } catch (IncompleteDraft failed) {
            finish(id, token, FAILED, failed.getMessage(), failed.completed(), failed.runId(), null);
        } catch (RuntimeException failed) {
            log.warn("合同起草任务失败 taskId={} errorType={}", id, failed.getClass().getSimpleName());
            finish(id, token, FAILED, "初稿生成失败", task.getCompletedChapters(), null, null);
        }
    }

    /** 由租约持有者写入终态并释放并发限制，只有合并成功后才清除检查点。 */
    private void finish(Long id, String token, String status, String message, int completed, Long runId, String draft) {
        var update = leased(id, token).set(CtTemplateDraftTask::getStatus, status).set(CtTemplateDraftTask::getMessage, message)
                .set(CtTemplateDraftTask::getCompletedChapters, completed).set(CtTemplateDraftTask::getRunId, runId)
                .set(CtTemplateDraftTask::getDraftJson, draft)
                .set(SUCCEEDED.equals(status), CtTemplateDraftTask::getCheckpointJson, null)
                .set(CtTemplateDraftTask::getActiveKey, null).set(CtTemplateDraftTask::getLeaseToken, null)
                .set(CtTemplateDraftTask::getLeaseExpireTime, null);
        tasks.update(null, update);
    }

    private static LocalDateTime nextLease() { return LocalDateTime.now().plusSeconds(LEASE_SECONDS); }

    private static LambdaUpdateWrapper<CtTemplateDraftTask> leased(Long id, String token) {
        return new LambdaUpdateWrapper<CtTemplateDraftTask>().eq(CtTemplateDraftTask::getId, id)
                .eq(CtTemplateDraftTask::getStatus, RUNNING).eq(CtTemplateDraftTask::getLeaseToken, token);
    }

    private void updateLeased(Long id, LambdaUpdateWrapper<CtTemplateDraftTask> update) {
        if (tasks.update(null, update) != 1) {
            log.debug("合同起草任务租约已失效 taskId={}", id);
            throw new CancellationException();
        }
    }

    private CtTemplateDraftTask requireOwnedTask(Long taskId, LambdaQueryWrapper<CtTemplateDraftTask> query) {
        var task = tasks.selectOne(query.eq(CtTemplateDraftTask::getId, taskId));
        if (task == null) throw new BusinessException(404, "起草任务不存在");
        return task;
    }

    private static LambdaQueryWrapper<CtTemplateDraftTask> owned(Owner owner) {
        return new LambdaQueryWrapper<CtTemplateDraftTask>().eq(CtTemplateDraftTask::getUserId, owner.userId())
                .eq(CtTemplateDraftTask::getTenantId, owner.tenantId());
    }

    private Owner currentOwner() {
        Long userId = UserContext.getCurrentUserId();
        Long tenantId = TenantContextHolder.getTenantId();
        if (userId == null || TenantContextHolder.isIgnore() || (tenantId == null && Boolean.TRUE.equals(tenants.getEnable()))) {
            throw new BusinessException(403, "缺少有效的合同起草授权");
        }
        return new Owner(userId, tenantId == null ? 1L : tenantId);
    }

    private static AiDraftTaskResponse response(CtTemplateDraftTask task) {
        return new AiDraftTaskResponse(task.getId(), task.getTemplateId(), task.getCategoryId(),
                task.getTemplateName() == null ? task.getCategoryName() : task.getTemplateName(),
                task.getStatus(), task.getCompletedChapters(), task.getChapterCount(), task.getMessage(), task.getRunId(), task.getCreateTime());
    }

    private record Owner(Long userId, Long tenantId) {}
}
