package com.forge.modules.ai.agent.experience;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Decision;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Sharing;
import com.forge.modules.ai.entity.AiExperience;
import com.forge.modules.ai.entity.AiExperienceContribution;
import com.forge.modules.ai.entity.AiExperienceCopy;
import com.forge.modules.ai.mapper.AiExperienceContributionMapper;
import com.forge.modules.ai.mapper.AiExperienceCopyMapper;
import com.forge.modules.ai.mapper.AiExperienceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.forge.modules.ai.agent.experience.ExperienceService.conflict;

/** 租户内的贡献授权。本人同意只产生租户记录，独立授权通过才创建平台副本。 */
@Service
@RequiredArgsConstructor
public class ContributionService {
    private static final String REQUESTED = "REQUESTED";
    private static final String SUBMIT = "ai:experience:submit";
    private static final String RUN = "ai:agent:query";
    private final ExperienceService experience;
    private final ExperienceTraceService trace;
    private final AiExperienceMapper candidates;
    private final AiExperienceContributionMapper requests;
    private final AiExperienceCopyMapper copies;

    /** 本人的全部租户分享都可追踪，包含升级前的候选。未主动申请的记录没有贡献状态。 */
    @Transactional(readOnly = true)
    public PageResult<Sharing> mine(long page, long size) {
        long tenant = experience.requireTenant(SUBMIT, RUN);
        var rows = candidates.selectPage(new Page<>(page, size), experience.scoped(tenant)
                .eq(AiExperience::getUserId, UserContext.getCurrentUserId()).orderByDesc(AiExperience::getId));
        List<Long> ids = rows.getRecords().stream().map(AiExperience::getId).toList();
        Map<Long, AiExperienceContribution> applications = new HashMap<>();
        if (!ids.isEmpty()) {
            requests.selectList(scope(tenant).in(AiExperienceContribution::getCandidateId, ids)
                    .eq(AiExperienceContribution::getUserId, UserContext.getCurrentUserId()))
                    .forEach(r -> applications.put(r.getCandidateId(), r));
        }
        var states = copyStates(applications.values().stream().map(AiExperienceContribution::getCopyId)
                .filter(Objects::nonNull).toList());
        var list = rows.getRecords().stream().map(row -> sharing(row, applications.get(row.getId()), states)).toList();
        return PageResult.of(list, rows.getTotal(), page, size);
    }

    /** 只按本人贡献记录中的单向关联读取平台处理状态，不接收客户端提供的副本编号。 */
    private Map<Long, String> copyStates(List<Long> ids) {
        Map<Long, String> result = new HashMap<>();
        if (!ids.isEmpty()) {
            copies.selectList(new LambdaQueryWrapper<AiExperienceCopy>().select(AiExperienceCopy::getId, AiExperienceCopy::getState)
                    .in(AiExperienceCopy::getId, ids)).forEach(c -> result.put(c.getId(), c.getState()));
        }
        return result;
    }

    /** 租户授权队列仅显示待处理的本人明确申请，不能代替贡献者发起。 */
    @Transactional(readOnly = true)
    public PageResult<Sharing> queue(long page, long size) {
        long tenant = reviewer();
        var rows = requests.selectPage(new Page<>(page, size), scope(tenant)
                .eq(AiExperienceContribution::getState, REQUESTED).orderByDesc(AiExperienceContribution::getId));
        var ids = rows.getRecords().stream().map(AiExperienceContribution::getCandidateId).toList();
        Map<Long, AiExperience> sources = new HashMap<>();
        if (!ids.isEmpty()) candidates.selectList(experience.scoped(tenant).in(AiExperience::getId, ids))
                .forEach(row -> sources.put(row.getId(), row));
        var list = rows.getRecords().stream().filter(r -> sources.containsKey(r.getCandidateId()))
                .map(r -> sharing(sources.get(r.getCandidateId()), r, Map.of())).toList();
        return PageResult.of(list, rows.getTotal(), page, size);
    }

    private Sharing sharing(AiExperience row, AiExperienceContribution request, Map<Long, String> states) {
        if (request == null) return new Sharing(experience.entry(row), matchesDraft(row), null, null, null);
        String state = request.getCopyId() == null ? request.getState()
                : states.getOrDefault(request.getCopyId(), request.getState());
        return new Sharing(experience.entry(row), matchesDraft(row), request.getId(), state, request.getCreateTime());
    }

    // 合并后只能由与完整工作稿一致的贡献者确认，不能借用其他候选补充的步骤。
    private boolean matchesDraft(AiExperience row) {
        return row.getDraftHash() != null && row.getDraftHash().equals(AgentSkillCatalog.fingerprint(
                row.getSkillCode(), row.getTitle(), row.getDescription(), row.getInstructions()));
    }

    /** 锁定原候选后检查一次性授权，重复提交不能重新打开已经撤回或拒绝的申请。 */
    @Transactional(rollbackFor = Exception.class)
    public Long request(long id, Submit input) {
        long tenant = experience.requireTenant(SUBMIT, RUN, "ai:experience:contribute");
        if (!Boolean.TRUE.equals(input.accepted())) throw new BusinessException("请另行确认贡献通用方法给平台");
        var row = candidates.selectOne(experience.scoped(tenant).eq(AiExperience::getUserId, UserContext.getCurrentUserId())
                .eq(AiExperience::getId, id).eq(AiExperience::getState, "ADOPTED").last("FOR UPDATE"));
        if (row == null) throw new BusinessException(404, "未找到本人已采纳的候选");
        experience.verify(row, input.fingerprint());
        if (!matchesDraft(row)) throw new BusinessException("合并稿与本人方法不一致，无法申请贡献");
        var existing = requests.selectOne(scope(tenant).eq(AiExperienceContribution::getCandidateId, id));
        if (existing != null) {
            if (REQUESTED.equals(existing.getState())) return existing.getId();
            throw conflict();
        }
        var request = new AiExperienceContribution();
        request.setTenantId(tenant);
        request.setUserId(row.getUserId());
        request.setCandidateId(id);
        request.setFingerprint(input.fingerprint());
        request.setState(REQUESTED);
        request.setCreateBy(row.getUserId());
        request.setUpdateBy(row.getUserId());
        if (requests.insert(request) != 1) throw conflict();
        return request.getId();
    }

    /** 授权前本人随时可撤回，即使发起贡献的权限已被收回。 */
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(long id) {
        var request = lock(experience.requireTenant(SUBMIT, RUN), id, true);
        finish(request, "WITHDRAWN");
    }

    /** 拒绝无需读取来源。批准须复核同一贡献者、原白名单步骤、已发布版本及所选评测。 */
    @Transactional(rollbackFor = Exception.class)
    public void decide(long id, Decision decision) {
        long tenant = reviewer();
        var request = lock(tenant, id, false);
        if (!request.getFingerprint().equals(decision.fingerprint())) throw conflict();
        if (!Boolean.TRUE.equals(decision.approve())) {
            finish(request, "DENIED");
            return;
        }
        experience.requireTenant("ai:evaluation:query", "ai:evaluation:report");
        var row = candidates.selectOne(experience.scoped(tenant).eq(AiExperience::getId, request.getCandidateId())
                .eq(AiExperience::getUserId, request.getUserId()).eq(AiExperience::getState, "ADOPTED"));
        if (row == null) throw conflict();
        experience.verify(row, request.getFingerprint());
        var run = experience.source(tenant, row.getUserId(), row.getRunId(), true);
        var safe = MethodRefinement.rebuild(experience.extract(run), row.getFingerprint());
        if (!matchesDraft(row)) throw conflict();
        var report = trace.evidence(row, decision.batchId());
        var copy = PlatformExperienceService.snapshot(safe, report, UserContext.getCurrentUserId());
        if (copies.insert(copy) != 1) throw conflict();
        request.setCopyId(copy.getId());
        request.setBatchId(report.batchId());
        finish(request, "AUTHORIZED");
    }

    private long reviewer() {
        return experience.requireTenant("ai:experience:authorize", "ai:experience:review", "ai:tenant-skill:query");
    }

    private LambdaQueryWrapper<AiExperienceContribution> scope(long tenant) {
        return new LambdaQueryWrapper<AiExperienceContribution>().eq(AiExperienceContribution::getTenantId, tenant);
    }

    private AiExperienceContribution lock(long tenant, long id, boolean owner) {
        var user = UserContext.getCurrentUserId();
        var row = requests.selectOne(scope(tenant).eq(AiExperienceContribution::getId, id)
                .eq(owner, AiExperienceContribution::getUserId, user).last("FOR UPDATE"));
        if (row == null) throw new BusinessException(404, "贡献申请不存在");
        if (!owner && user.equals(row.getUserId())) throw new BusinessException(403, "不能授权本人的贡献");
        if (!REQUESTED.equals(row.getState())) throw conflict();
        return row;
    }

    private void finish(AiExperienceContribution request, String state) {
        var user = UserContext.getCurrentUserId();
        var update = new LambdaUpdateWrapper<AiExperienceContribution>()
                .eq(AiExperienceContribution::getTenantId, request.getTenantId()).eq(AiExperienceContribution::getId, request.getId())
                .eq(AiExperienceContribution::getState, REQUESTED).eq(AiExperienceContribution::getFingerprint, request.getFingerprint())
                .set(AiExperienceContribution::getState, state).set(AiExperienceContribution::getUpdateBy, user)
                .set(AiExperienceContribution::getUpdateTime, LocalDateTime.now())
                .set(!"WITHDRAWN".equals(state), AiExperienceContribution::getReviewerId, user)
                .set(request.getCopyId() != null, AiExperienceContribution::getCopyId, request.getCopyId())
                .set(request.getBatchId() != null, AiExperienceContribution::getBatchId, request.getBatchId());
        if (requests.update(null, update) != 1) throw conflict();
    }
}
