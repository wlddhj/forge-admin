package com.forge.modules.ai.agent.evaluation;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Options;
import com.forge.modules.ai.dto.agent.Evaluation.Pilot;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.Review;
import com.forge.modules.ai.dto.agent.Evaluation.Save;
import com.forge.modules.ai.dto.agent.Evaluation.Start;
import com.forge.modules.ai.dto.agent.Evaluation.Ticket;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.mapper.AiEvaluationItemMapper;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import com.forge.modules.ai.service.AiTenantSkillBindingService;
import com.forge.modules.ai.service.EvaluationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** 管理评测版本、入队、人工复核和限定租户的试点。事务中不执行模型或业务工具。 */
@Service
@RequiredArgsConstructor
public class EvaluationService {
    private final EvaluationStore store;
    private final EvaluationReports reports;
    private final EvaluationRules rules;
    private final EvaluationPlanner planner;
    private final EvaluationTask task;
    private final AgentTaskRuntime runtime;
    private final AiEvaluationSetMapper sets;
    private final AiEvaluationBatchMapper batches;
    private final AiEvaluationItemMapper items;
    private final AiAgentConfigMapper agents;
    private final AiTenantSkillBindingService bindings;
    private final AiSharedConfigAccess shared;
    private final ObjectMapper json;
    private final EvaluationScenarios scenarios;
    private final EvaluationSources sources;

    /** 维护者无需模型试跑权限即可读取可新建的场景及公开示例。 */
    public List<EvaluationScenario> scenarios() {
        store.tenant();
        return scenarios.available();
    }

    /** 目录按当前租户和已授权的技能版本过滤。 */
    public Options options() {
        store.tenant();
        return planner.options();
    }

    /** 只追加评测集版本。旧标签页并发保存不允许覆盖或分叉。 */
    @Transactional(rollbackFor = Exception.class)
    public long save(Save request) {
        var row = new AiEvaluationSet();
        row.setTenantId(store.tenant());
        row.setCreateBy(UserContext.getCurrentUserId());
        if (!Boolean.TRUE.equals(request.confirmed())) throw new BusinessException("请确认样本已获授权并脱敏");
        var data = request.data();
        var definition = scenarios.definition(data.scenario());
        if (definition != null && definition.strategy() != data.grading()) {
            throw new BusinessException("评分策略与业务场景不一致");
        }
        rules.validate(data);
        row.setName(data.name().trim());
        row.setScenario(data.scenario());
        row.setContent(json.writeValueAsString(data));
        row.setFingerprint(DigestUtil.sha256Hex(row.getContent()));
        row.setSampleCount(data.samples().size());
        if (request.previousId() == null) {
            // 新建拒绝伪造编码和提交前已失效的目标。已有版本仍可按原场景修订，不得换场景。
            if (scenarios.available().stream().noneMatch(s -> s.code().equals(data.scenario()))) {
                throw new BusinessException("该评测场景已不可用，请重新选择已启用的场景");
            }
            sources.validate(data, null);
            row.setSeriesKey(UUID.randomUUID().toString());
            row.setRevision(1);
        } else {
            var previous = store.dataset(request.previousId());
            if (!previous.getScenario().equals(data.scenario())) throw new BusinessException("修订不能改变场景");
            var previousData = json.readValue(previous.getContent(), Dataset.class);
            sources.validate(data, previousData);
            if (previousData.grading() != data.grading()) {
                throw new BusinessException("修订不能改变评分策略");
            }
            if (previous.getFingerprint().equals(row.getFingerprint())) throw new BusinessException("内容未变化");
            row.setSeriesKey(previous.getSeriesKey());
            row.setRevision(previous.getRevision() + 1);
        }
        try {
            sets.insert(row);
        } catch (DuplicateKeyException conflict) {
            throw new BusinessException(409, "已有更新的版本，请基于最新版本修订");
        }
        return row.getId();
    }

    /** 同一事务内创建批次和任务，任务入队失败则不保留空批次。 */
    @Transactional(rollbackFor = Exception.class)
    public Ticket start(Start request) {
        return enqueue(request, null, null);
    }

    /** 复测沿用旧评测集和双侧指纹，原报告及人工结论保持不变。 */
    @Transactional(rollbackFor = Exception.class)
    public Ticket rerun(long id) {
        var frozen = json.readValue(store.batch(id, false).getPlanJson(), Plan.class);
        return enqueue(frozen.start(), frozen, id);
    }

    private Ticket enqueue(Start request, Plan frozen, Long originId) {
        var set = store.dataset(request.setId());
        var plan = planner.prepare(request, set, frozen).plan();
        var batch = new AiEvaluationBatch();
        batch.setTenantId(store.tenant());
        batch.setCreateBy(UserContext.getCurrentUserId());
        batch.setSetId(set.getId());
        batch.setOriginId(originId);
        batch.setAgentId(request.agentId());
        batch.setFactor(request.choice().factor());
        batch.setPlanJson(json.writeValueAsString(plan));
        batch.setPilotState("NONE");
        batches.insert(batch);
        var ticket = new Ticket(batch.getId());
        var queued = runtime.submit(task, new AgentTaskRuntime.Submission<>(set.getSeriesKey(), batch.getId().toString(),
                "评测 · " + set.getName() + " v" + set.getRevision(), set.getSampleCount() * 2, ticket));
        if (batches.update(new LambdaUpdateWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, batch.getTenantId()).eq(AiEvaluationBatch::getId, batch.getId())
                .isNull(AiEvaluationBatch::getTaskId).set(AiEvaluationBatch::getTaskId, queued.id())) != 1) {
            throw new BusinessException("关联评测任务失败");
        }
        return ticket;
    }

    /** 只允许对指定批次未复核的单侧结果提交一次，不覆盖自动结论。 */
    @Transactional(rollbackFor = Exception.class)
    public void review(long id, long itemId, Review request) {
        var batch = store.batch(id, true);
        long user = UserContext.getCurrentUserId();
        if (items.update(new LambdaUpdateWrapper<AiEvaluationItem>()
                .eq(AiEvaluationItem::getTenantId, batch.getTenantId()).eq(AiEvaluationItem::getBatchId, id)
                .eq(AiEvaluationItem::getId, itemId).isNull(AiEvaluationItem::getVerdict)
                .set(AiEvaluationItem::getVerdict, request.verdict())
                .set(AiEvaluationItem::getCommentText, request.comment().trim())
                .set(AiEvaluationItem::getReviewerId, user).set(AiEvaluationItem::getUpdateBy, user)
                .set(AiEvaluationItem::getReviewTime, LocalDateTime.now())) != 1) {
            throw new BusinessException(409, "结果不存在或已复核，请刷新报告");
        }
    }

    /** 目标限当前租户和原评测 Agent。发布时重新检查门槛，回退不依赖候选仍可用。 */
    @Transactional(rollbackFor = Exception.class)
    public void pilot(long id, Pilot request, boolean rollback) {
        var batch = store.batch(id, true);
        var plan = json.readValue(batch.getPlanJson(), Plan.class);
        String expected = rollback ? "ACTIVE" : "NONE";
        if (!expected.equals(batch.getPilotState()) || request.agentId() != batch.getAgentId()
                || !request.fingerprint().equals(plan.fingerprint())) {
            throw new BusinessException(409, "试点状态、目标或版本已变化");
        }
        boolean skill = "SKILL".equals(batch.getFactor());
        if (skill ? !EvaluationPlanner.canBind() : !EvaluationPlanner.has("ai:agent:config")) {
            throw new BusinessException(403, "缺少目标配置或技能绑定权限");
        }
        if (!skill) shared.requirePlatformWriter();
        if (!rollback) {
            // 锁定目标全局配置后核对指纹，租户和活跃 Agent 的唯一索引防止叠加试点。
            if (agents.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                    .eq(AiAgentConfig::getId, batch.getAgentId()).last("FOR UPDATE")) == null) {
                throw new BusinessException("目标 Agent 不存在");
            }
            var report = reports.report(id);
            if (!report.blockers().isEmpty()) throw new BusinessException(409, report.blockers().getFirst());
            planner.prepare(plan.start(), store.dataset(batch.getSetId()), plan);
        }
        if (skill) {
            // 绑定服务重新校验版本发布状态和当前租户授权，比较旧值后才写入，避免回退覆盖手工调整。
            var selection = rollback
                    ? new SkillDtos.Selection(false, plan.candidate().skills(), plan.inherited(), plan.previous())
                    : new SkillDtos.Selection(plan.inherited(), plan.previous(), false, plan.candidate().skills());
            bindings.update(0, batch.getAgentId(), selection);
        }
        long user = UserContext.getCurrentUserId();
        var change = new LambdaUpdateWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, batch.getTenantId()).eq(AiEvaluationBatch::getId, id)
                .eq(AiEvaluationBatch::getPilotState, expected).set(AiEvaluationBatch::getUpdateBy, user)
                .set(AiEvaluationBatch::getActiveAgentId, rollback ? null : batch.getAgentId())
                .set(AiEvaluationBatch::getPilotState, rollback ? "REVERTED" : "ACTIVE");
        if (rollback) {
            change.set(AiEvaluationBatch::getRollbackBy, user).set(AiEvaluationBatch::getRollbackNote, request.note().trim())
                    .set(AiEvaluationBatch::getRollbackTime, LocalDateTime.now());
        } else {
            change.set(AiEvaluationBatch::getPublishBy, user).set(AiEvaluationBatch::getPublishNote, request.note().trim())
                    .set(AiEvaluationBatch::getPublishTime, LocalDateTime.now());
        }
        try {
            if (batches.update(change) != 1) throw new BusinessException(409, "试点状态已变化");
        } catch (DuplicateKeyException conflict) {
            throw new BusinessException(409, "当前租户该 Agent 已有试点，请先回退原试点");
        }
    }
}
