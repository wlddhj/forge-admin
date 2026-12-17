package com.forge.modules.ai.agent.evaluation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.agent.Evaluation;
import com.forge.modules.ai.dto.agent.Evaluation.Batch;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Judgment;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.Point;
import com.forge.modules.ai.dto.agent.Evaluation.Report;
import com.forge.modules.ai.dto.agent.Evaluation.ResultRow;
import com.forge.modules.ai.dto.agent.Evaluation.SetRow;
import com.forge.modules.ai.entity.AiAgentTask;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.entity.AiEvaluationSet;
import com.forge.modules.ai.mapper.AiAgentTaskMapper;
import com.forge.modules.ai.mapper.AiEvaluationBatchMapper;
import com.forge.modules.ai.mapper.AiEvaluationItemMapper;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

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
    public Evaluation.Page<Batch> batches(int number, int size) {
        var page = batches.selectPage(page(number, size), new LambdaQueryWrapper<AiEvaluationBatch>()
                .eq(AiEvaluationBatch::getTenantId, store.tenant())
                .select(AiEvaluationBatch.class, f -> !"planJson".equals(f.getProperty()))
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
                trend(batch), blockers, row.getPublishNote(), row.getPublishTime(), row.getRollbackNote(), row.getRollbackTime());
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
