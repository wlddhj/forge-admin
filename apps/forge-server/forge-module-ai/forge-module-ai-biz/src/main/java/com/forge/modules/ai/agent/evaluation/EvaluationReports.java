package com.forge.modules.ai.agent.evaluation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.agent.Evaluation;
import com.forge.modules.ai.dto.agent.Evaluation.Batch;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Judgment;
import com.forge.modules.ai.dto.agent.Evaluation.PilotStats;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.Point;
import com.forge.modules.ai.dto.agent.Evaluation.Report;
import com.forge.modules.ai.dto.agent.Evaluation.ResultRow;
import com.forge.modules.ai.dto.agent.Evaluation.Rollout;
import com.forge.modules.ai.dto.agent.Evaluation.SetRow;
import com.forge.modules.ai.entity.AiAgentTask;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.mapper.AiAgentTaskMapper;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.mapper.AiEvaluationItemMapper;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import com.forge.modules.ai.service.EvaluationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 租户内共享的样本目录与评测报告。批量读取任务进度，列表不读取输入和回答。 */
@Service
@RequiredArgsConstructor
public class EvaluationReports {
    private final EvaluationStore store;
    private final AiEvaluationSetMapper sets;
    private final AiEvaluationBatchMapper batches;
    private final AiEvaluationItemMapper items;
    private final AiAgentTaskMapper tasks;
    private final EvaluationRules rules;
    private final ObjectMapper json;
    private final EvaluationScenarios scenarios;
    private final EvaluationPlanner planner;

    /** 历史版本可以复测，按创建顺序倒排。 */
    public Evaluation.Page<SetRow> sets(int number, int size) {
        var page = sets.selectPage(page(number, size), catalog().orderByDesc(AiEvaluationSet::getId));
        return new Evaluation.Page<>(page.getRecords().stream().map(s -> new SetRow(s.getId(), s.getSeriesKey(),
                s.getRevision(), s.getName(), s.getScenario(), scenarios.name(s.getScenario()), s.getSampleCount(), s.getFingerprint(),
                s.getCreateTime())).toList(), page.getTotal());
    }

    private LambdaQueryWrapper<AiEvaluationSet> catalog() {
        return new LambdaQueryWrapper<AiEvaluationSet>().eq(AiEvaluationSet::getTenantId, store.tenant())
                .select(AiEvaluationSet.class, f -> !"content".equals(f.getProperty()));
    }

    private <T> Page<T> page(int number, int size) {
        if (number < 1 || size < 1 || size > 100) throw new BusinessException("分页参数无效");
        return new Page<>(number, size);
    }

    /** 编辑入口只能查看本租户指定的不可变修订。 */
    public Dataset dataset(long id) {
        return json.readValue(store.dataset(id).getContent(), Dataset.class);
    }

    /** 批次与任务只按本租户、类型、发起人、目标编号对应，不会返回通用任务的输入和检查点。 */
    /** 发布状态在数据库分页前筛选，始终限定本租户。 */
    public Evaluation.Page<Batch> batches(int number, int size, String pilotState) {
        var page = batches.selectPage(page(number, size), new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, store.tenant())
                .eq(pilotState != null && !pilotState.isBlank(), AiEvaluationBatch::getPilotState, pilotState)
                .select(AiEvaluationBatch.class, f -> !List.of("planJson", "releaseGuidance", "pilotMetrics").contains(f.getProperty()))
                .orderByDesc(AiEvaluationBatch::getId));
        return new Evaluation.Page<>(summaries(page.getRecords()), page.getTotal());
    }

    private List<Batch> summaries(List<AiEvaluationBatch> rows) {
        if (rows.isEmpty()) return List.of();
        var versions = sets.selectList(catalog().in(AiEvaluationSet::getId,
                rows.stream().map(AiEvaluationBatch::getSetId).distinct().toList())).stream()
                .collect(Collectors.toMap(AiEvaluationSet::getId, Function.identity()));
        var progress = tasks.selectList(new LambdaQueryWrapper<AiAgentTask>()
                .select(AiAgentTask::getId, AiAgentTask::getUserId, AiAgentTask::getSubjectKey,
                        AiAgentTask::getStatus, AiAgentTask::getCompletedCount)
                .eq(AiAgentTask::getTenantId, store.tenant()).eq(AiAgentTask::getTaskType, EvaluationTask.CODE)
                .in(AiAgentTask::getId, rows.stream().map(AiEvaluationBatch::getTaskId).toList()))
                .stream().collect(Collectors.toMap(AiAgentTask::getId, Function.identity()));
        return rows.stream().map(row -> {
            var set = versions.get(row.getSetId());
            var task = progress.get(row.getTaskId());
            boolean found = task != null && row.getCreateBy().equals(task.getUserId())
                    && row.getId().toString().equals(task.getSubjectKey());
            return new Batch(row.getId(), set.getId(), set.getName(), set.getScenario(),
                    scenarios.name(set.getScenario()), set.getRevision(),
                    set.getSampleCount(), row.getAgentId(), row.getFactor(), row.getTaskId(),
                    found ? task.getStatus() : "ARCHIVED", found ? task.getCompletedCount() : 0,
                    row.getOriginId(), row.getPilotState(), row.getCreateTime());
        }).toList();
    }

    /** 同一读事务生成明细、门槛和趋势，避免逐项写入时分子分母错位。 */
    @Transactional(readOnly = true)
    public Report report(long id) {
        var row = store.batch(id, false);
        var batch = summaries(List.of(row)).getFirst();
        var data = dataset(batch.setId());
        var plan = json.readValue(row.getPlanJson(), Plan.class);
        var results = items.selectList(new LambdaQueryWrapper<AiEvaluationItem>()
                .eq(AiEvaluationItem::getTenantId, store.tenant()).eq(AiEvaluationItem::getBatchId, id)
                .orderByAsc(AiEvaluationItem::getSampleNo).orderByAsc(AiEvaluationItem::getSide));
        var base = rules.metrics(results, "BASE", batch.sampleCount());
        var candidate = rules.metrics(results, "CANDIDATE", batch.sampleCount());
        var blockers = rules.blockers(batch, plan.matchesBaseline(), data.limits(), base, candidate);
        return new Report(batch, data, plan, results.stream().map(this::result).toList(), base, candidate,
                trend(batch), blockers, row.getPublishNote(), row.getPublishTime(), row.getRollbackNote(), row.getRollbackTime(),
                rollout(row, plan, data, blockers));
    }

    /** 只有在试点期间查询运行。结束后读取决策快照，避免日志清理或迟到审批改写发布依据。 */
    private Rollout rollout(AiEvaluationBatch row, Plan plan, Dataset dataset, List<String> blockers) {
        if ("NONE".equals(row.getPilotState())) return null;
        var reasons = new ArrayList<String>();
        PilotStats stats;
        if ("ACTIVE".equals(row.getPilotState())) {
            stats = liveStats(row, plan);
            reasons.addAll(blockers);
            if (stats.succeeded() == 0) reasons.add("至少需要一次成功的真实试点运行");
            // 发布事务在锁定目标后重新生成报告。无法核对现状时仍可读旧报告、回退，不能发布。
            if (!EvaluationPlanner.has("ai:agent:query")) {
                reasons.add("缺少核对当前 Agent 的权限");
            } else {
                try {
                    planner.verifyLive(plan, dataset);
                } catch (BusinessException unavailable) {
                    reasons.add("当前配置与候选不一致或不可用，请检查模型、指导、技能和授权");
                }
            }
        } else {
            stats = row.getPilotMetrics() == null ? null : json.readValue(row.getPilotMetrics(), PilotStats.class);
        }
        var model = plan.candidate().model();
        BigDecimal cost = null;
        if (stats != null && stats.calls() > 0 && stats.missingUsage() == 0
                && model.inputPrice() != null && model.inputPrice().signum() > 0
                && model.outputPrice() != null && model.outputPrice().signum() > 0) {
            cost = model.inputPrice().multiply(BigDecimal.valueOf(stats.tokensIn()))
                    .add(model.outputPrice().multiply(BigDecimal.valueOf(stats.tokensOut())))
                    .movePointLeft(3).setScale(9, RoundingMode.HALF_UP);
        }
        return new Rollout(stats, cost, reasons, row.getPreviousReleaseId(), row.getReleaseTime(), row.getReleaseNote());
    }

    /** 只接受通过 store.batch 读取的当前租户批次。回退不以原评测任务仍存在为前提。 */
    PilotStats liveStats(AiEvaluationBatch row, Plan plan) {
        return batches.pilotStats(row.getTenantId(), row.getAgentId(), row.getId(), plan.candidate().model().id());
    }

    private ResultRow result(AiEvaluationItem i) {
        return new ResultRow(i.getId(), i.getSampleNo(), i.getSide(), i.getOutcome(), i.getOutputText(), i.getReason(),
                i.getDurationMs(), i.getInputTokens(), i.getOutputTokens(), i.getEstimatedCost(), i.getVerdict(),
                i.getCommentText(), i.getReviewTime(),
                i.getJudgeJson() == null ? null : json.readValue(i.getJudgeJson(), Judgment.class));
    }

    /** 同一版本、同一 Agent 和同一因素才可对比。未完成的历史批次不绘制成质量下降。 */
    private List<Point> trend(Batch batch) {
        var recent = batches.selectList(new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, store.tenant()).eq(AiEvaluationBatch::getSetId, batch.setId())
                .eq(AiEvaluationBatch::getAgentId, batch.agentId()).eq(AiEvaluationBatch::getFactor, batch.factor())
                .le(AiEvaluationBatch::getId, batch.id()).orderByDesc(AiEvaluationBatch::getId).last("LIMIT 10"));
        if (recent.isEmpty()) return List.of();
        var grouped = items.selectList(new LambdaQueryWrapper<AiEvaluationItem>()
                .select(AiEvaluationItem.class, f -> !List.of("outputText", "reason", "commentText", "judgeJson", "judgeUntil").contains(f.getProperty()))
                .eq(AiEvaluationItem::getTenantId, store.tenant())
                .in(AiEvaluationItem::getBatchId, recent.stream().map(AiEvaluationBatch::getId).toList()))
                .stream().collect(Collectors.groupingBy(AiEvaluationItem::getBatchId));
        var result = new ArrayList<Point>();
        for (var row : recent) {
            var records = grouped.getOrDefault(row.getId(), List.of());
            if (records.size() != 2 * batch.sampleCount()) continue;
            var plan = json.readValue(row.getPlanJson(), Plan.class);
            result.add(new Point(row.getId(), row.getCreateTime(), plan.base().fingerprint(), plan.candidate().fingerprint(),
                    rules.metrics(records, "BASE", batch.sampleCount()), rules.metrics(records, "CANDIDATE", batch.sampleCount())));
        }
        Collections.reverse(result);
        return result;
    }
}
