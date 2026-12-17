package com.forge.modules.ai.agent.experience;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Comparison;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Score;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Trace;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Usage;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Version;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiExperience;
import com.forge.modules.ai.mapper.AiExperienceMapper;
import com.forge.modules.ai.service.AiTenantSkillService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.forge.modules.ai.service.EvaluationPlanner.has;

/** 从已采纳候选出发追溯技能版本。运行引用与离线对照分列，不能将运行成功当作质量通过。 */
@Service
@RequiredArgsConstructor
public class ExperienceTraceService {
    private final AiExperienceMapper candidates;
    private final ExperienceService experience;
    private final AiTenantSkillService skills;
    private final ObjectMapper json;

    /** 仅对租户审阅人展示当前租户的版本，费用和报告分别沿用 5B 权限。 */
    @Transactional(readOnly = true)
    public Trace trace(long id) {
        long tenant = experience.requireTenant("ai:experience:review", "ai:tenant-skill:query");
        var row = candidates.selectOne(experience.scoped(tenant).eq(AiExperience::getId, id)
                .eq(AiExperience::getState, "ADOPTED"));
        if (row == null) throw new BusinessException(404, "未找到已采纳的经验");
        var detail = skills.detail(row.getSkillId());
        boolean cost = has("ai:cost:tenant");
        boolean evaluation = has("ai:evaluation:query") && has("ai:evaluation:report");
        Map<String, Usage> usage = new HashMap<>();
        if (cost && !detail.versions().isEmpty()) {
            candidates.usage(tenant, row.getSkillCode()).forEach(item -> usage.put(item.ref(), item));
        }
        var reports = evaluation && !detail.versions().isEmpty() ? comparisons(tenant, row.getSkillCode()) : Map.<String, Comparison>of();
        var versions = detail.versions().stream().map(v -> {
            String ref = "tenant:" + v.ref();
            return new Version(ref, v.state(), row.getDraftHash().equals(v.fingerprint()),
                    cost ? usage.getOrDefault(ref, new Usage(ref, 0, 0, BigDecimal.ZERO, 0)) : null, reports.get(ref));
        }).toList();
        return new Trace(row.getSkillId(), row.getSkillCode(), row.getDraftHash(), detail.skill().state(),
                row.getDraftHash().equals(detail.fingerprint()), cost, evaluation, versions);
    }

    /** 平台的版本追溯只读取全局技能，不反向查询申请方、租户候选、评测批次或运行。 */
    static Trace platform(SkillDtos.Detail detail, String hash) {
        return new Trace(detail.skill().id(), detail.skill().code(), hash, detail.skill().state(),
                hash.equals(detail.fingerprint()), false, false, detail.versions().stream()
                .map(v -> new Version("platform:" + v.ref(), v.state(), hash.equals(v.fingerprint()), null, null)).toList());
    }

    /** 只接受已发布且内容一致的有效版本，防止把后续改稿或别的技能的成绩用作授权依据。 */
    Comparison evidence(AiExperience row, Long batchId) {
        if (batchId == null) throw new BusinessException("请先核对已发布原稿的技能版本对照评测");
        var reports = comparisons(row.getTenantId(), row.getSkillCode());
        for (var item : reports.entrySet()) {
            if (item.getValue().batchId() != batchId) continue;
            String ref = item.getKey().substring("tenant:".length());
            if (candidates.lockVersion(row.getTenantId(), ref, row.getDraftHash()) != null) return item.getValue();
        }
        throw new BusinessException(409, "版本或最新评测已变化，请重新核对");
    }

    private record Selected(long batchId, String baseline) {}

    /** 解析冻结配置而非字符串猜测对照方向，每个固定版本只采用最近一份完成的配对报告。 */
    private Map<String, Comparison> comparisons(long tenant, String code) {
        var selected = new HashMap<String, Selected>();
        for (var batch : candidates.evaluated(tenant, code)) {
            var plan = json.readTree(batch.getPlanJson());
            var candidate = plan.path("candidate").path("skills");
            var base = plan.path("base").path("skills");
            if (!candidate.isArray() || candidate.size() != 1 || !base.isArray() || base.size() > 1) continue;
            String ref = candidate.get(0).asString("");
            String baseline = base.isEmpty() ? null : base.get(0).asString("");
            if (!ref.startsWith("tenant:" + code + "@") || ref.equals(baseline)) continue;
            selected.putIfAbsent(ref, new Selected(batch.getId(), baseline));
        }
        if (selected.isEmpty()) return Map.of();
        // 先按版本去重再批量汇总，避免每个发布版本各自查询两遍结果表。
        var before = new HashMap<Long, Score>();
        var after = new HashMap<Long, Score>();
        List<Long> batches = selected.values().stream().map(Selected::batchId).toList();
        for (var score : candidates.scores(tenant, batches)) {
            if ("BASE".equals(score.side())) before.put(score.batchId(), score);
            if ("CANDIDATE".equals(score.side())) after.put(score.batchId(), score);
        }
        var result = new HashMap<String, Comparison>();
        selected.forEach((ref, item) -> {
            var base = before.get(item.batchId());
            var candidate = after.get(item.batchId());
            if (base != null && candidate != null && base.samples() == candidate.samples()) {
                result.put(ref, new Comparison(item.batchId(), item.baseline(), base, candidate));
            }
        });
        return result;
    }
}
