package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.db.TenantBaseDO;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiSkill;
import com.forge.modules.ai.entity.AiSkillAudit;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.service.AiSkillService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** 平台和租户私有技能共享审核流程，持久化类型由各自服务固定。所有写入均在同一短事务中追加审计记录。 */
@RequiredArgsConstructor
public abstract class AbstractSkillServiceImpl<S extends AiSkill, V extends AiSkillVersion, A extends AiSkillAudit>
        implements AiSkillService {
    private final BaseMapper<S> skills;
    private final BaseMapper<V> versions;
    private final BaseMapper<A> audits;
    private final TenantProperties tenants;
    private final SkillTrialRunner trials;
    private final SkillImpactTracker impacts;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final AgentRuntime runtime;
    private final SkillCreatorAgent creator;

    private final Class<S> draftType;
    private final Class<V> versionType;
    private final Class<A> auditType;
    private final Supplier<S> newDraft;
    private final Supplier<V> newVersion;
    private final Supplier<A> newAudit;
    private final boolean tenantOwned;

    /** 租户范围只取自服务端上下文，单租户模式下也显式带上租户条件。 */
    private Long owner() {
        return tenantOwned ? TenantSkillScope.current(tenants) : null;
    }

    private <T extends TenantBaseDO> LambdaQueryWrapper<T> query(Class<T> type) {
        var query = new LambdaQueryWrapper<>(type);
        if (tenantOwned) query.eq(TenantBaseDO::getTenantId, owner());
        return query;
    }

    private long operator() {
        var user = UserContext.get();
        if (user == null || user.getUserId() == null || user.getUserId() <= 0
                || !tenantOwned && Boolean.TRUE.equals(tenants.getEnable()) && !user.isPlatformAdmin()) {
            throw new BusinessException(403, "无权访问该技能中心");
        }
        if (tenantOwned) TenantSkillScope.checkUser(tenants);
        return user.getUserId();
    }

    @Override
    public SkillDtos.PageResult page(String keyword, String state, int pageNum, int pageSize) {
        operator();
        if (pageNum < 1 || pageSize < 1 || pageSize > 1000) throw new BusinessException("分页范围错误");
        var query = query(draftType)
                .select(AiSkill::getId, AiSkill::getSkillCode, AiSkill::getSkillName, AiSkill::getDescription,
                        AiSkill::getState, AiSkill::getRevision, AiSkill::getLatestVersion, AiSkill::getUpdateTime)
                .eq(state != null && !state.isBlank(), AiSkill::getState, state)
                .orderByDesc(AiSkill::getUpdateTime, AiSkill::getId);
        if (keyword != null && !keyword.isBlank()) {
            query.and(w -> w.like(AiSkill::getSkillCode, keyword.strip()).or().like(AiSkill::getSkillName, keyword.strip()));
        }
        var page = skills.selectPage(new Page<>(pageNum, pageSize), query);
        return new SkillDtos.PageResult(page.getRecords().stream().map(this::item).toList(), page.getTotal());
    }

    @Override
    @Transactional(readOnly = true)
    public SkillDtos.Detail detail(long id) {
        long user = operator();
        var skill = load(id);
        var history = audits.selectList(query(auditType)
                        .select(auditType, field -> !"trial_report".equals(field.getColumn()))
                        .eq(AiSkillAudit::getSkillCode, skill.getSkillCode()).orderByDesc(AiSkillAudit::getId).last("LIMIT 100"))
                .stream().map(a -> new SkillDtos.Audit(a.getActionCode(), a.getRevision(), a.getSkillRef(),
                        a.getContentHash(), a.getCommentText(), a.getCreateBy(), a.getCreateTime())).toList();
        var releases = versions.selectList(query(versionType)
                        .eq(AiSkillVersion::getSkillCode, skill.getSkillCode()).orderByDesc(AiSkillVersion::getVersionNo))
                .stream().map(v -> new SkillDtos.Version(v.getSkillRef(), v.getSkillName(), v.getDescription(),
                        v.getInstructions(), v.getState(), v.getContentHash(), v.getCreateTime())).toList();
        return new SkillDtos.Detail(item(skill), skill.getInstructions(), skill.getContentHash(), skill.getAuthorId(),
                skill.getSubmitterId(), skill.getReviewerId(), canReview(skill, user), report(skill), releases, history);
    }

    private SkillDtos.Item item(AiSkill s) {
        return new SkillDtos.Item(s.getId(), s.getSkillCode(), s.getSkillName(), s.getDescription(), s.getState(),
                s.getRevision(), s.getLatestVersion(), s.getUpdateTime());
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AgentOutcome.View<SkillDtos.Content> generate(SkillDtos.Generate request) {
        operator();
        // 多租户下运行记录必须归属具体租户。尚无技能主键，入口标识由服务端固定，不能用需求原文作标识。
        TenantSkillScope.current(tenants);
        var run = runtime.runOn(creator, tenantOwned ? "tenant" : "platform", () -> request);
        // 只转换已验收的建议，失败时保留运行编号与原因，避免覆盖用户上次编辑的预览。
        var content = run.value() == null ? null : run.value().content();
        return new AgentOutcome.View<>(run.runId(), run.status(), content, run.failureReason(), run.failureCode());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long create(SkillDtos.Draft request) {
        return createDraft(request, null);
    }

    /** 共用编码、正文和作者校验。来源说明仅由内部调用方提供，不从技能编辑请求绑定。 */
    protected Long createDraft(SkillDtos.Draft request, String source) {
        long user = operator();
        if (request.revision() != 0 || AgentSkillCatalog.reserved(request.code())) {
            throw new BusinessException("新技能须使用未保留的编码和初始修订号");
        }
        var skill = newDraft.get();
        skill.setTenantId(owner());
        skill.setSkillCode(request.code());
        skill.setLatestVersion(0);
        skill.setRevision(1);
        skill.setCreateBy(user);
        draft(skill, request, user);
        try {
            skills.insert(skill);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "该技能编码已使用");
        }
        append(skill, "EDIT", null, skill.getContentHash(), source, null);
        return skill.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void edit(long id, SkillDtos.Draft request) {
        long user = operator();
        var skill = lock(id, request.revision());
        requireState(skill, "DRAFT", "RETURNED", "PUBLISHED", "APPROVED");
        if (!skill.getSkillCode().equals(request.code())) throw new BusinessException("技能编码不可变更");
        draft(skill, request, user);
        save(skill, "EDIT", null, null);
    }

    private void draft(AiSkill skill, SkillDtos.Draft request, long user) {
        var content = new SkillDtos.Content(request.code(), request.name(), request.description(), request.instructions());
        if (!content.supported()) {
            throw new BusinessException("仅支持纯文本方法和列表，禁止模板、HTML、链接、图片和控制字符，请检查字段长度");
        }
        skill.setSkillName(content.name());
        skill.setDescription(content.description());
        skill.setInstructions(content.instructions());
        String fingerprint = AgentSkillCatalog.fingerprint(skill.getSkillCode(), content.name(), content.description(), content.instructions());
        // 仅重新保存相同内容不能转移作者身份并让原作者获得自审资格。
        if (!fingerprint.equals(skill.getContentHash())) skill.setAuthorId(user);
        skill.setContentHash(fingerprint);
        skill.setState("DRAFT");
        skill.setSubmitterId(null);
        skill.setReviewerId(null);
        skill.setTrialReport(null);
        skill.setUpdateBy(user);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SkillDtos.Trial trial(long id, int revision) {
        long user = operator();
        var skill = load(id);
        check(skill, revision);
        requireState(skill, "DRAFT");
        var baseline = latestAvailable(skill.getSkillCode());
        var trial = trials.compare(skill, baseline, user);
        // 外呼期间有人改稿或停用基准版时，旧结果不能成为新版的送审依据。
        transactions.executeWithoutResult(tx -> {
            var current = lock(id, revision);
            requireState(current, "DRAFT");
            if (!Objects.equals(trial.baselineRef(), baselineRef(current))) {
                throw new BusinessException(409, "对照版本已变化，请重新试跑");
            }
            current.setTrialReport(json.writeValueAsString(trial));
            save(current, "TRIAL", null, "结构通过 " + trial.candidate().stream().filter(SkillDtos.Sample::valid).count()
                    + "/" + trial.candidate().size());
        });
        return trial;
    }

    private AiSkillVersion latestAvailable(String code) {
        return versions.selectOne(query(versionType).eq(AiSkillVersion::getSkillCode, code)
                .eq(AiSkillVersion::getState, "ACTIVE").orderByDesc(AiSkillVersion::getVersionNo).last("LIMIT 1"));
    }

    private String baselineRef(AiSkill skill) {
        var baseline = latestAvailable(skill.getSkillCode());
        return baseline == null ? null : baseline.getSkillRef();
    }

    private SkillDtos.Trial report(AiSkill skill) {
        return skill.getTrialReport() == null ? null : json.readValue(skill.getTrialReport(), SkillDtos.Trial.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submit(long id, int revision) {
        long user = operator();
        var skill = lock(id, revision);
        requireState(skill, "DRAFT");
        var trial = report(skill);
        if (trial == null || !trial.fingerprint().equals(skill.getContentHash())
                || !Objects.equals(trial.baselineRef(), baselineRef(skill))
                || trial.candidate().isEmpty() || !trial.candidate().stream().allMatch(SkillDtos.Sample::valid)) {
            throw new BusinessException("送审前须对当前内容完成对照试跑，并通过候选版本的输出格式检查");
        }
        skill.setSubmitterId(user);
        skill.setState("REVIEW");
        save(skill, "SUBMIT", null, null);
    }

    private boolean canReview(AiSkill skill, long user) {
        return "REVIEW".equals(skill.getState()) && !Objects.equals(user, skill.getAuthorId())
                && !Objects.equals(user, skill.getSubmitterId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void review(long id, SkillDtos.Review request) {
        long user = operator();
        var skill = lock(id, request.revision());
        requireState(skill, "REVIEW");
        if (!canReview(skill, user)) throw new BusinessException(403, "工作稿作者和送审人不能审核本次内容");
        if (!skill.getContentHash().equals(request.fingerprint())) throw new BusinessException(409, "送审内容已变化");
        skill.setReviewerId(user);
        skill.setState(request.approve() ? "APPROVED" : "RETURNED");
        save(skill, request.approve() ? "APPROVE" : "RETURN", null, request.comment().strip());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String publish(long id, int revision) {
        long user = operator();
        var skill = lock(id, revision);
        requireState(skill, "APPROVED");
        int next = skill.getLatestVersion() + 1;
        var version = newVersion.get();
        version.setTenantId(owner());
        version.setSkillRef(skill.getSkillCode() + "@" + next);
        version.setVersionNo(next);
        version.setSkillCode(skill.getSkillCode());
        version.setSkillName(skill.getSkillName());
        version.setDescription(skill.getDescription());
        version.setInstructions(skill.getInstructions());
        version.setContentHash(skill.getContentHash());
        version.setState("ACTIVE");
        version.setAuthorId(skill.getAuthorId());
        version.setReviewerId(skill.getReviewerId());
        version.setCreateBy(user);
        version.setUpdateBy(user);
        AgentSkillCatalog.published(version);
        versions.insert(version);
        skill.setLatestVersion(next);
        skill.setState("PUBLISHED");
        save(skill, "PUBLISH", version.getSkillRef(), null);
        return version.getSkillRef();
    }

    @Override
    public SkillDtos.Impact impact(long id, String ref) {
        operator();
        version(load(id), ref, false);
        return impacts.preview(ref, owner());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retire(long id, String ref, SkillDtos.Retirement request, boolean withdraw) {
        long user = operator();
        var skill = skills.selectOne(query(draftType).eq(AiSkill::getId, id).last("FOR UPDATE"));
        if (skill == null) throw new BusinessException(404, "技能不存在");
        var version = version(skill, ref, true);
        if (!"ACTIVE".equals(version.getState()) && !(withdraw && "DISABLED".equals(version.getState()))) {
            throw new BusinessException(409, "版本状态已变化");
        }
        impacts.confirm(ref, owner(), request.impactHash(), withdraw);
        int changed = versions.update(null, new LambdaUpdateWrapper<V>(versionType)
                .eq(tenantOwned, AiSkillVersion::getTenantId, owner())
                .eq(AiSkillVersion::getId, version.getId()).eq(AiSkillVersion::getState, version.getState())
                .set(AiSkillVersion::getState, withdraw ? "WITHDRAWN" : "DISABLED").set(AiSkillVersion::getUpdateBy, user));
        if (changed != 1) throw new BusinessException(409, "版本状态已变化");
        append(skill, withdraw ? "WITHDRAW" : "DISABLE", ref, version.getContentHash(), request.reason().strip(), null);
    }

    private AiSkillVersion version(AiSkill skill, String ref, boolean lock) {
        var query = query(versionType)
                .eq(AiSkillVersion::getSkillCode, skill.getSkillCode()).eq(AiSkillVersion::getSkillRef, ref);
        if (lock) query.last("FOR UPDATE");
        var version = versions.selectOne(query);
        if (version == null || !ref.equals(version.getSkillRef())) throw new BusinessException(404, "版本不存在");
        return version;
    }

    private S load(long id) {
        var row = skills.selectOne(query(draftType).eq(AiSkill::getId, id));
        if (row == null) throw new BusinessException(404, "技能不存在");
        return row;
    }

    /** 所有工作稿修改使用同一行锁，比较客户端修订号并核对送审内容。 */
    private S lock(long id, int revision) {
        var row = skills.selectOne(query(draftType).eq(AiSkill::getId, id).last("FOR UPDATE"));
        if (row == null) throw new BusinessException(404, "技能不存在");
        check(row, revision);
        return row;
    }

    private void check(AiSkill skill, int revision) {
        if (skill.getRevision() != revision || !skill.getContentHash().equals(AgentSkillCatalog.fingerprint(
                skill.getSkillCode(), skill.getSkillName(), skill.getDescription(), skill.getInstructions()))) {
            throw new BusinessException(409, "修订号或内容已变化，请刷新后重试");
        }
    }

    private void requireState(AiSkill skill, String... allowed) {
        if (!List.of(allowed).contains(skill.getState())) throw new BusinessException(409, "当前状态不支持该操作");
    }

    private void save(S skill, String action, String ref, String comment) {
        skill.setRevision(skill.getRevision() + 1);
        skill.setUpdateTime(null);
        skill.setUpdateBy(operator());
        if (skills.update(skill, query(draftType).eq(AiSkill::getId, skill.getId())) != 1) throw new BusinessException(409, "技能已变化");
        append(skill, action, ref, skill.getContentHash(), comment, "TRIAL".equals(action) ? skill.getTrialReport() : null);
    }

    /** 操作历史记录当次操作的目标指纹。停用旧版时该指纹可能不同于当前工作稿。 */
    private void append(AiSkill skill, String action, String ref, String hash, String comment, String report) {
        var row = newAudit.get();
        row.setTenantId(owner());
        row.setSkillCode(skill.getSkillCode());
        row.setActionCode(action);
        row.setRevision(skill.getRevision());
        row.setSkillRef(ref);
        row.setContentHash(hash);
        row.setCommentText(comment);
        row.setTrialReport(report);
        row.setCreateBy(operator());
        row.setUpdateBy(row.getCreateBy());
        audits.insert(row);
    }
}
