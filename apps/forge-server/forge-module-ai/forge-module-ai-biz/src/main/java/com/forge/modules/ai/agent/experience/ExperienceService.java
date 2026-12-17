package com.forge.modules.ai.agent.experience;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Adopt;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Reject;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Statistics;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Merge;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentRunStep;
import com.forge.modules.ai.entity.AiExperience;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiExperienceMapper;
import com.forge.modules.ai.service.AiTenantSkillService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 经验只流向当前租户的工作稿。验收、审阅和发布是独立操作，任何操作都不能自动修改线上绑定。 */
@Service
@RequiredArgsConstructor
public class ExperienceService {
    private static final String PENDING = "PENDING";
    private static final String SUBMIT = "ai:experience:submit";
    private static final String RUN = "ai:agent:query";
    private static final String REVIEW = "ai:experience:review";
    private static final String QUERY = "ai:tenant-skill:query";
    private static final String EDIT = "ai:tenant-skill:edit";
    private final AiExperienceMapper candidates;
    private final AiAgentRunMapper runs;
    private final AiAgentRunStepMapper steps;
    private final TenantProperties tenants;
    // 通过专用接口固定私有技能目录，不能由调用方选择存储范围。
    private final AiTenantSkillService skills;

    /** 服务内复查完整的权限组合，避免其他入口借用审阅权限创建技能。 */
    long requireTenant(String... permissions) {
        long tenant = TenantSkillScope.checkUser(tenants);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()
                || !auth.getAuthorities().stream().map(a -> a.getAuthority()).toList().containsAll(List.of(permissions))) {
            throw new BusinessException(403, "缺少经验复用所需权限");
        }
        return tenant;
    }

    /** 即使能查看他人的运行也不得代为验收。采纳时按原提交人复核，不给审阅人开放原始运行查询。 */
    AiAgentRun source(long tenant, long user, long id, boolean lock) {
        var run = runs.selectOne(new LambdaQueryWrapper<AiAgentRun>()
                .select(AiAgentRun::getTenantId, AiAgentRun::getUserId, AiAgentRun::getId,
                        AiAgentRun::getTeamId, AiAgentRun::getFinalAnswer)
                .eq(AiAgentRun::getTenantId, tenant).eq(AiAgentRun::getUserId, user).eq(AiAgentRun::getId, id)
                .eq(AiAgentRun::getTriggerType, "CONVERSATION").eq(AiAgentRun::getStatus, AiAgentRun.STATUS_SUCCEEDED)
                .last(lock, "FOR UPDATE"));
        if (run == null || run.getFinalAnswer() == null || run.getFinalAnswer().isBlank()) {
            throw new BusinessException(404, "来源运行不可用，仅支持本人已成功的 Agent 或团队对话");
        }
        return run;
    }

    AiExperience extract(AiAgentRun run) {
        // 步骤表按运行追加，不含逻辑删除列。只取必要字段，审批恢复可能重置序号，按落库顺序去重。
        var trace = steps.selectList(new LambdaQueryWrapper<AiAgentRunStep>()
                .select(AiAgentRunStep::getStepType, AiAgentRunStep::getStatus, AiAgentRunStep::getToolName,
                        AiAgentRunStep::getModelId)
                .eq(AiAgentRunStep::getTenantId, run.getTenantId()).eq(AiAgentRunStep::getRunId, run.getId())
                .orderByAsc(AiAgentRunStep::getId));
        return ExperienceExtractor.extract(run, trace);
    }

    LambdaQueryWrapper<AiExperience> scoped(long tenant) {
        return new LambdaQueryWrapper<AiExperience>().eq(AiExperience::getTenantId, tenant);
    }

    private AiExperience original(AiAgentRun run) {
        return candidates.selectOne(scoped(run.getTenantId()).eq(AiExperience::getRunId, run.getId())
                .eq(AiExperience::getUserId, run.getUserId()));
    }

    /** 预览不写库。已经验收的来源返回冻结的候选和处理结果。 */
    @Transactional(readOnly = true)
    public Entry preview(long runId) {
        var run = source(requireTenant(SUBMIT, RUN), UserContext.getCurrentUserId(), runId, false);
        var existing = original(run);
        return entry(existing != null ? existing : extract(run));
    }

    /** 本人验收时重新提取并比对预览。同一来源串行处理，重复提交只返回原记录，不可重新打开终态。 */
    @Transactional(rollbackFor = Exception.class)
    public Entry submit(long runId, Submit input) {
        long tenant = requireTenant(SUBMIT, RUN);
        if (!Boolean.TRUE.equals(input.accepted())) throw new BusinessException("请先确认结果已验收并同意分享方法");
        var run = source(tenant, UserContext.getCurrentUserId(), runId, true);
        var existing = original(run);
        var row = existing == null ? confirmed(run, input.fingerprint()) : existing;
        verify(row, input.fingerprint());
        if (existing == null) {
            row.setState(PENDING);
            row.setCreateBy(row.getUserId());
            row.setUpdateBy(row.getUserId());
            try {
                if (candidates.insert(row) != 1) throw conflict();
            } catch (DuplicateKeyException ex) {
                throw conflict();
            }
        }
        return entry(row);
    }

    /** 复核来源和用户确认的指纹，AI 变体只能由获准使用辅助提炼的人提交。 */
    AiExperience confirmed(AiAgentRun run, String fingerprint) {
        var base = extract(run);
        if (base.getFingerprint().equals(fingerprint)) return base;
        var refined = MethodRefinement.rebuild(base, fingerprint);
        requireTenant("ai:experience:assist", "ai:agent:run");
        return refined;
    }

    /** 只提示同租户、本人可独立处理的同类待审方法，排除撤回、已结束和本人提交的记录。 */
    public List<Entry> similar(long id) {
        long tenant = requireTenant(REVIEW, QUERY);
        var row = candidates.selectOne(scoped(tenant).eq(AiExperience::getId, id).eq(AiExperience::getState, PENDING));
        if (row == null || Objects.equals(row.getUserId(), UserContext.getCurrentUserId())) return List.of();
        return candidates.selectList(scoped(tenant).ne(AiExperience::getId, id)
                        .ne(AiExperience::getUserId, UserContext.getCurrentUserId()).eq(AiExperience::getState, PENDING)
                        .eq(AiExperience::getTitle, row.getTitle()).eq(AiExperience::getDescription, row.getDescription())
                        .orderByDesc(AiExperience::getId).last("LIMIT 10")).stream()
                .filter(other -> compatible(row, other)).map(this::entry).toList();
    }

    // 仅折叠同内容或末尾补充了一步的方法，较长的一份就是可完整预览的合并结果。
    private boolean compatible(AiExperience first, AiExperience second) {
        String a = first.getInstructions();
        String b = second.getInstructions();
        return first.getTitle().equals(second.getTitle()) && first.getDescription().equals(second.getDescription())
                && (a.equals(b) || a.startsWith(b + "\n") || b.startsWith(a + "\n"));
    }

    /** 固定顺序锁定两份候选，分别验签和回避，同一事务只创建一份工作稿，双方独立保留采纳记录。 */
    @Transactional(rollbackFor = Exception.class)
    public Long merge(long id, Merge input) {
        long tenant = requireTenant(REVIEW, QUERY, EDIT);
        if (id == input.otherId()) throw conflict();
        var first = pending(tenant, Math.min(id, input.otherId()), false);
        var second = pending(tenant, Math.max(id, input.otherId()), false);
        verify(first, first.getId() == id ? input.fingerprint() : input.otherFingerprint());
        verify(second, second.getId() == id ? input.fingerprint() : input.otherFingerprint());
        if (!compatible(first, second)) throw conflict();
        source(tenant, first.getUserId(), first.getRunId(), true);
        source(tenant, second.getUserId(), second.getRunId(), true);
        var main = first.getInstructions().length() >= second.getInstructions().length() ? first : second;
        var peer = main == first ? second : first;
        createDraft(main, input.code());
        peer.setSkillId(main.getSkillId());
        peer.setSkillCode(main.getSkillCode());
        peer.setDraftHash(main.getDraftHash());
        finish(peer, "ADOPTED");
        return main.getSkillId();
    }

    /** 与审阅列表使用相同的权限和租户范围。可审阅数排除本人提交，不要求另有转稿编辑权。 */
    public Statistics statistics() {
        long tenant = requireTenant(REVIEW, QUERY);
        return candidates.statistics(tenant, UserContext.getCurrentUserId());
    }

    /** 只有当前租户审阅人可以浏览队列。列表包含脱敏方法和处理结果，不返回可查询他人原文的凭证。 */
    public PageResult<Entry> page(String state, long page, long size) {
        var filter = scoped(requireTenant(REVIEW, QUERY)).eq(state != null && !state.isBlank(), AiExperience::getState, state)
                .orderByDesc(AiExperience::getId);
        var result = candidates.selectPage(new Page<>(page, size), filter);
        return PageResult.of(result.getRecords().stream().map(this::entry).toList(), result.getTotal(), page, size);
    }

    Entry entry(AiExperience row) {
        return new Entry(row.getId(), row.getRunId(), Objects.equals(row.getUserId(), UserContext.getCurrentUserId()),
                row.getTitle(), row.getDescription(), row.getInstructions(), row.getFingerprint(), row.getState(),
                row.getReason(), row.getSkillId(), row.getSkillCode(), row.getDraftHash(), row.getCreateTime(), row.getUpdateTime());
    }

    /** 先锁候选再检查归属，审批、撤回只能有一方成功。管理员不豁免本人回避。 */
    private AiExperience pending(long tenant, long id, boolean owner) {
        var row = candidates.selectOne(scoped(tenant).eq(AiExperience::getId, id)
                .eq(owner, AiExperience::getUserId, UserContext.getCurrentUserId()).last("FOR UPDATE"));
        if (row == null) throw new BusinessException(404, "经验候选不存在");
        if (!owner && Objects.equals(row.getUserId(), UserContext.getCurrentUserId())) {
            throw new BusinessException(403, "提交人不能审阅本人的经验");
        }
        if (!PENDING.equals(row.getState())) throw conflict();
        return row;
    }

    /** 待审时允许提交人撤回，保留来源编号以阻止重放。 */
    @Transactional(rollbackFor = Exception.class)
    public void withdraw(long id) {
        var row = pending(requireTenant(SUBMIT, RUN), id, true);
        finish(row, "WITHDRAWN");
    }

    /** 驳回只记录固定原因，即使原会话已删除也允许结束审阅。 */
    @Transactional(rollbackFor = Exception.class)
    public void reject(long id, Reject input) {
        var row = pending(requireTenant(REVIEW, QUERY), id, false);
        if (!Reject.validReason(input.reason())) throw new BusinessException("请选择有效的驳回原因");
        verify(row, input.fingerprint());
        row.setReason(input.reason());
        finish(row, "REJECTED");
    }

    /** 只创建全新私有草稿。技能、技能审计和采纳结果同事务写入，编码冲突或任一写入失败均保留待审状态。 */
    @Transactional(rollbackFor = Exception.class)
    public Long adopt(long id, Adopt input) {
        long tenant = requireTenant(REVIEW, QUERY, EDIT);
        var row = pending(tenant, id, false);
        verify(row, input.fingerprint());
        // 原会话被删除或运行失效后不能继续转稿。只转换确认时冻结的内容，不重新生成替代版本。
        source(tenant, row.getUserId(), row.getRunId(), true);
        return createDraft(row, input.code());
    }

    private Long createDraft(AiExperience row, String code) {
        var draft = new SkillDtos.Draft(code, row.getTitle(), row.getDescription(), row.getInstructions(), 0);
        row.setSkillId(skills.createFromExperience(draft, row.getId()));
        row.setSkillCode(draft.code());
        row.setDraftHash(AgentSkillCatalog.fingerprint(draft.code(), draft.name(), draft.description(), draft.instructions()));
        finish(row, "ADOPTED");
        return row.getSkillId();
    }

    void verify(AiExperience row, String fingerprint) {
        if (!row.getFingerprint().equals(fingerprint)
                || !row.getFingerprint().equals(ExperienceExtractor.fingerprint(row))) throw conflict();
    }

    private void finish(AiExperience row, String state) {
        var update = new LambdaUpdateWrapper<AiExperience>()
                .eq(AiExperience::getId, row.getId()).eq(AiExperience::getTenantId, row.getTenantId())
                .eq(AiExperience::getState, PENDING).eq(AiExperience::getFingerprint, row.getFingerprint())
                .set(AiExperience::getUpdateBy, UserContext.getCurrentUserId())
                .set(AiExperience::getState, state).set(AiExperience::getUpdateTime, LocalDateTime.now())
                .set(!"WITHDRAWN".equals(state), AiExperience::getReviewerId, UserContext.getCurrentUserId())
                .set(row.getReason() != null, AiExperience::getReason, row.getReason())
                .set(row.getSkillId() != null, AiExperience::getSkillId, row.getSkillId())
                .set(row.getSkillId() != null, AiExperience::getSkillCode, row.getSkillCode())
                .set(row.getSkillId() != null, AiExperience::getDraftHash, row.getDraftHash());
        if (candidates.update(null, update) != 1) throw conflict();
    }

    static BusinessException conflict() {
        return new BusinessException(409, "经验内容或状态已变化，请刷新后核对");
    }
}
