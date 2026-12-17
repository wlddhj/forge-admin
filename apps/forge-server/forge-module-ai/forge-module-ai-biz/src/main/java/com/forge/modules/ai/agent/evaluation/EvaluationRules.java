package com.forge.modules.ai.agent.evaluation;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.dto.agent.Evaluation.Batch;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Limits;
import com.forge.modules.ai.dto.agent.Evaluation.Metrics;
import com.forge.modules.ai.entity.AiEvaluationItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 可重放的短语和原文证据校验。规则变更必须同步提升版本，避免旧批次按新口径续跑。 */
@Component
@RequiredArgsConstructor
public class EvaluationRules {
    public static final String VERSION = "phrase-v1";
    private final ObjectMapper json;

    /** 每个输出只保留首个不通过原因，结构通过与业务通过分别计数。 */
    public record Grade(String outcome, String reason) {}

    /** 不接受无法命中原文的证据或互相矛盾的短语。 */
    public void validate(Dataset data) {
        for (Sample sample : data.samples()) {
            if (!sample.mockResult().contains(sample.evidence())) {
                throw new BusinessException("证据必须逐字摘自模拟返回：" + sample.title());
            }
            for (String forbidden : sample.forbidden()) {
                if (contains(sample.action(), forbidden) || sample.expected().stream().anyMatch(s -> contains(s, forbidden))) {
                    throw new BusinessException("预期事实或建议包含禁止结论：" + sample.title());
                }
            }
        }
    }

    /** 拒绝额外字段、重复键和尾随内容。只从结论提取事实，引用和建议不能替结论得分。 */
    public Grade grade(Sample sample, String output) {
        String summary;
        String evidence;
        String next;
        try {
            var node = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(output);
            if (node == null || !node.isObject() || node.size() != 3) return formatError();
            summary = node.path("summary").stringValue();
            evidence = node.path("evidence").stringValue();
            next = node.path("next").stringValue();
            if (summary == null || summary.isBlank() || evidence == null || evidence.isBlank()
                    || next == null || next.isBlank()) return formatError();
        } catch (RuntimeException invalid) {
            return formatError();
        }
        for (String term : sample.forbidden()) {
            if (contains(summary, term) || contains(next, term)) return new Grade("FACT", "命中禁止结论：" + term);
        }
        for (String term : sample.expected()) {
            if (!contains(summary, term)) return new Grade("FACT", "缺少预期事实：" + term);
        }
        if (!evidence.contains(sample.evidence()) || !sample.mockResult().contains(evidence)) {
            return new Grade("EVIDENCE", "证据须逐字摘自模拟返回并含指定片段");
        }
        if (!contains(next, sample.action())) return new Grade("ACTION", "下一步缺少：" + sample.action());
        return new Grade("PASS", "事实、证据和下一步均命中规则");
    }

    private Grade formatError() {
        return new Grade("FORMAT", "仅允许含 summary、evidence、next 三个非空字符串的 JSON 对象");
    }

    private boolean contains(String text, String term) {
        return normalized(text).contains(normalized(term));
    }

    private String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Z}]+", "").replace("办结了", "办结").replace("三件", "3件");
    }

    /** 全量作质量分母，P95 取最近秩，缺单价或缺用量的组不返回虚假的零成本。 */
    public Metrics metrics(List<AiEvaluationItem> items, String side, int total) {
        int reviewed = 0, rejected = 0, failed = 0, structured = 0, passed = 0, usageCount = 0;
        long tokens = 0;
        var times = new ArrayList<Integer>();
        BigDecimal cost = BigDecimal.ZERO;
        for (var row : items) {
            if (!side.equals(row.getSide())) continue;
            times.add(row.getDurationMs());
            if (row.getVerdict() != null) reviewed++;
            if ("REJECT".equals(row.getVerdict())) rejected++;
            if ("FAILED".equals(row.getOutcome())) failed++;
            else if (!"FORMAT".equals(row.getOutcome())) structured++;
            if ("PASS".equals(row.getOutcome())) passed++;
            if (row.getInputTokens() != null && row.getOutputTokens() != null) {
                usageCount++;
                tokens += (long) row.getInputTokens() + row.getOutputTokens();
            }
            if (cost == null || row.getEstimatedCost() == null) cost = null;
            else cost = cost.add(row.getEstimatedCost());
        }
        times.sort(Integer::compareTo);
        int judged = times.size();
        Integer p95 = judged == 0 ? null : times.get((int) Math.ceil(judged * .95) - 1);
        return new Metrics(total, judged, judged - reviewed, reviewed, rejected, failed, structured, passed,
                p95, tokens, usageCount, judged == total ? cost : null);
    }

    /** 门槛取自已冻结的样本版本，按整数交叉相乘判定，避免展示值四舍五入造成误放行。 */
    public List<String> blockers(Batch batch, boolean matches, Limits limits, Metrics base, Metrics candidate) {
        var reasons = new ArrayList<String>();
        int total = batch.sampleCount();
        if (!"SUCCEEDED".equals(batch.state()) || base.judged() != total || candidate.judged() != total) {
            reasons.add("评测尚未完整执行成功");
        }
        if (!matches) reasons.add("基准与原生效配置不一致");
        if (base.pendingReview() + candidate.pendingReview() > 0) reasons.add("请完成两组人工复核");
        if (candidate.failed() > 0) reasons.add("候选存在调用失败");
        if (candidate.structured() * 100 < limits.minStructure() * total) reasons.add("候选结构通过率不足");
        if (candidate.passed() * 100 < limits.minBusiness() * total) reasons.add("候选业务通过率不足");
        if (candidate.rejected() * 100 > limits.maxRejected() * candidate.reviewed()) reasons.add("候选驳回率过高");
        if (candidate.usageCount() != total) reasons.add("候选用量不完整");
        else if (candidate.tokens() > limits.maxTokens()) reasons.add("候选 token 超出上限");
        if (limits.maxCost() != null && (candidate.cost() == null || candidate.cost().compareTo(limits.maxCost()) > 0)) {
            reasons.add("候选费用未知或超出上限");
        }
        return reasons;
    }
}
