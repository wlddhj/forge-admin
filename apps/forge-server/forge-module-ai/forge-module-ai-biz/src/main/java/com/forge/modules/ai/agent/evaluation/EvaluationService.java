package com.forge.modules.ai.agent.evaluation;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Options;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.Review;
import com.forge.modules.ai.dto.agent.Evaluation.Save;
import com.forge.modules.ai.dto.agent.Evaluation.Start;
import com.forge.modules.ai.dto.agent.Evaluation.Ticket;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.mapper.AiEvaluationItemMapper;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import com.forge.modules.ai.service.EvaluationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** 管理评测版本、入队、人工复核。事务中不执行模型或业务工具。 */
@Service
@RequiredArgsConstructor
public class EvaluationService {
    private final EvaluationStore store;
    private final EvaluationRules rules;
    private final EvaluationPlanner planner;
    private final EvaluationTask task;
    private final AgentTaskRuntime runtime;
    private final AiEvaluationSetMapper sets;
    private final AiEvaluationBatchMapper batches;
    private final AiEvaluationItemMapper items;
    private final ObjectMapper json;
    private final EvaluationScenarios scenarios;
    private final EvaluationSources sources;
    private final CostAdmission admission;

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
        var sides = planner.prepare(request, set, frozen);
        admission.requireModel(store.tenant(), sides.base().model());
        admission.requireModel(store.tenant(), sides.candidate().model());
        var plan = sides.plan();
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
}
