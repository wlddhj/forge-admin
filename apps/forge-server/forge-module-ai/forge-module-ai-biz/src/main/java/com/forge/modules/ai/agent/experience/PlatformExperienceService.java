package com.forge.modules.ai.agent.experience;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.dto.skill.ExperiencePlus.AcceptCopy;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Comparison;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Copy;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Trace;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiExperience;
import com.forge.modules.ai.entity.AiExperienceCopy;
import com.forge.modules.ai.mapper.AiExperienceCopyMapper;
import com.forge.modules.ai.service.AiSkillService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static com.forge.modules.ai.agent.experience.ExperienceService.conflict;
import static com.forge.modules.ai.service.EvaluationPlanner.has;

/** 平台只操作已授权副本和全局技能，无法通过此服务检索租户原始数据。 */
@Service
@RequiredArgsConstructor
public class PlatformExperienceService {
    private final AiExperienceCopyMapper copies;
    private final AiSkillService platformSkills;

    /** 仅供租户授权事务构造独立副本。单份随机值用于回避检查，避免对外暴露用户编号或稳定身份键。 */
    static AiExperienceCopy snapshot(AiExperience safe, Comparison report, long reviewer) {
        var copy = new AiExperienceCopy();
        copy.setTitle(safe.getTitle());
        copy.setDescription(safe.getDescription());
        copy.setInstructions(safe.getInstructions());
        copy.setSamples(report.candidate().samples());
        copy.setBasePass(report.base().passed());
        copy.setCandidatePass(report.candidate().passed());
        copy.setSalt(UUID.randomUUID().toString());
        copy.setAuthorGuard(guard(copy, safe.getUserId()));
        copy.setApproverGuard(guard(copy, reviewer));
        copy.setFingerprint(fingerprint(copy));
        copy.setState("PENDING");
        copy.setCreateBy(0L);
        copy.setUpdateBy(0L);
        return copy;
    }

    private static String fingerprint(AiExperienceCopy copy) {
        String key = "public-" + copy.getSalt() + "-" + copy.getSamples() + "-" + copy.getBasePass() + "-" + copy.getCandidatePass();
        return AgentSkillCatalog.fingerprint(key, copy.getTitle(), copy.getDescription(), copy.getInstructions());
    }

    private static String guard(AiExperienceCopy copy, long user) {
        return DigestUtil.sha256Hex(copy.getSalt() + ":" + user);
    }

    private long operator() {
        var user = UserContext.get();
        if (user == null || !user.isPlatformAdmin() || user.getUserId() == null || user.getUserId() <= 0
                || !has("ai:experience:platform") || !has("ai:skill:query")) {
            throw new BusinessException(403, "需要平台身份和平台经验审阅权限");
        }
        return user.getUserId();
    }

    private boolean independent(AiExperienceCopy copy, long user) {
        String key = guard(copy, user);
        return !key.equals(copy.getAuthorGuard()) && !key.equals(copy.getApproverGuard());
    }

    /** 平台仅返回脱敏投影。本人及租户授权人在切换身份后仍需回避。 */
    public PageResult<Copy> page(String state, long page, long size) {
        long user = operator();
        var rows = copies.selectPage(new Page<>(page, size), new LambdaQueryWrapper<AiExperienceCopy>()
                .eq(state != null && !state.isBlank(), AiExperienceCopy::getState, state).orderByDesc(AiExperienceCopy::getId));
        var list = rows.getRecords().stream().map(c -> new Copy(c.getId(), c.getTitle(), c.getDescription(),
                c.getInstructions(), c.getFingerprint(), c.getSamples(), c.getBasePass(), c.getCandidatePass(),
                c.getState(), "PENDING".equals(c.getState()) && independent(c, user), c.getSkillId(), c.getSkillCode(),
                c.getCreateTime())).toList();
        return PageResult.of(list, rows.getTotal(), page, size);
    }

    /** 审阅通过仅转工作稿，仍须按平台技能流程试跑、独立审核、发布和分发。 */
    @Transactional(rollbackFor = Exception.class)
    public Long adopt(long id, AcceptCopy input) {
        var copy = lock(id, input.fingerprint());
        if (!has("ai:skill:edit")) throw new BusinessException(403, "缺少平台技能编辑权限");
        if (!Boolean.TRUE.equals(input.checked())) throw new BusinessException("请确认已核对通用性、敏感信息及评测结果");
        var draft = new SkillDtos.Draft(input.code(), copy.getTitle(), copy.getDescription(), copy.getInstructions(), 0);
        copy.setSkillId(platformSkills.create(draft));
        copy.setSkillCode(draft.code());
        copy.setDraftHash(AgentSkillCatalog.fingerprint(draft.code(), draft.name(), draft.description(), draft.instructions()));
        finish(copy, "ADOPTED");
        return copy.getSkillId();
    }

    /** 驳回保留审阅凭证，不能再次转稿。 */
    @Transactional(rollbackFor = Exception.class)
    public void reject(long id, String fingerprint) {
        finish(lock(id, fingerprint), "REJECTED");
    }

    /** 从平台副本单向追溯平台技能，不获取租户引用清单。 */
    @Transactional(readOnly = true)
    public Trace trace(long id) {
        operator();
        var copy = copies.selectById(id);
        if (copy == null || !"ADOPTED".equals(copy.getState())) throw new BusinessException(404, "未找到已采纳的平台副本");
        return ExperienceTraceService.platform(platformSkills.detail(copy.getSkillId()), copy.getDraftHash());
    }

    private AiExperienceCopy lock(long id, String hash) {
        long user = operator();
        var copy = copies.selectOne(new LambdaQueryWrapper<AiExperienceCopy>()
                .eq(AiExperienceCopy::getId, id).last("FOR UPDATE"));
        if (copy == null) throw new BusinessException(404, "通用方法副本不存在");
        if (!independent(copy, user)) throw new BusinessException(403, "贡献者及租户授权人不能审阅该副本");
        if (!"PENDING".equals(copy.getState()) || !copy.getFingerprint().equals(hash)
                || !fingerprint(copy).equals(hash)) throw conflict();
        return copy;
    }

    private void finish(AiExperienceCopy copy, String state) {
        long user = UserContext.getCurrentUserId();
        var update = new LambdaUpdateWrapper<AiExperienceCopy>().eq(AiExperienceCopy::getId, copy.getId())
                .eq(AiExperienceCopy::getState, "PENDING").eq(AiExperienceCopy::getFingerprint, copy.getFingerprint())
                .set(AiExperienceCopy::getState, state).set(AiExperienceCopy::getReviewerId, user)
                .set(AiExperienceCopy::getUpdateBy, user).set(AiExperienceCopy::getUpdateTime, LocalDateTime.now())
                .set(copy.getSkillId() != null, AiExperienceCopy::getSkillId, copy.getSkillId())
                .set(copy.getSkillId() != null, AiExperienceCopy::getSkillCode, copy.getSkillCode())
                .set(copy.getSkillId() != null, AiExperienceCopy::getDraftHash, copy.getDraftHash());
        if (copies.update(null, update) != 1) throw conflict();
    }
}
