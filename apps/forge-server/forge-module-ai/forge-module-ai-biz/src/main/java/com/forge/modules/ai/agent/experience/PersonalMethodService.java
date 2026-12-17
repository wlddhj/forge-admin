package com.forge.modules.ai.agent.experience;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Method;
import com.forge.modules.ai.entity.AiPersonalMethod;
import com.forge.modules.ai.mapper.AiPersonalMethodMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 个人操作步骤由本人主动选用。没有全局检索、自动召回或定时任务入口。 */
@Service
@RequiredArgsConstructor
public class PersonalMethodService {
    private final ExperienceService experience;
    private final AiPersonalMethodMapper methods;
    private final MethodRefinement refinement;

    /** 仅对本地白名单摘要调用一次文本模型，结果尚未保存。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Entry assist(long runId) {
        long tenant = experience.requireTenant("ai:experience:submit", "ai:agent:query", "ai:experience:assist", "ai:agent:run");
        var run = experience.source(tenant, UserContext.getCurrentUserId(), runId, false);
        return experience.entry(refinement.suggest(experience.extract(run)));
    }

    /** 锁来源后重新生成用户看到的步骤，重复确认返回原记录，冲突时不覆盖。 */
    @Transactional(rollbackFor = Exception.class)
    public Method save(long runId, Submit input) {
        long tenant = tenant();
        if (!Boolean.TRUE.equals(input.accepted())) throw new BusinessException("请确认保存个人方法");
        var run = experience.source(tenant, UserContext.getCurrentUserId(), runId, true);
        var previous = methods.selectOne(owned(tenant).eq(AiPersonalMethod::getRunId, runId).last("FOR UPDATE"));
        if (previous != null) {
            if (!previous.getFingerprint().equals(input.fingerprint())) {
                throw new BusinessException("此来源已有其他版本，请在我的方法中核对");
            }
            return view(previous);
        }
        var confirmed = experience.confirmed(run, input.fingerprint());
        var method = new AiPersonalMethod();
        method.setTenantId(tenant);
        method.setUserId(run.getUserId());
        method.setRunId(runId);
        method.setTitle(confirmed.getTitle());
        method.setDescription(confirmed.getDescription());
        method.setInstructions(confirmed.getInstructions());
        method.setFingerprint(confirmed.getFingerprint());
        method.setCreateBy(run.getUserId());
        method.setUpdateBy(run.getUserId());
        if (methods.insert(method) != 1) throw ExperienceService.conflict();
        return view(method);
    }

    /** 仅列出本人在当前租户主动保存的方法。 */
    public PageResult<Method> page(long page, long size) {
        var result = methods.selectPage(new Page<>(page, size), owned(tenant()).orderByDesc(AiPersonalMethod::getId));
        return PageResult.of(result.getRecords().stream().map(this::view).toList(), result.getTotal(), page, size);
    }

    /** 使用前重新确认个人归属及未删除状态。 */
    public Method get(long id) {
        var row = methods.selectOne(owned(tenant()).eq(AiPersonalMethod::getId, id));
        if (row == null) throw new BusinessException(404, "个人方法不存在");
        return view(row);
    }

    /** 只删除个人收藏，不改变已另行确认的租户候选或贡献。 */
    @Transactional(rollbackFor = Exception.class)
    public void delete(long id) {
        if (methods.delete(owned(tenant()).eq(AiPersonalMethod::getId, id)) != 1) {
            throw new BusinessException(404, "个人方法不存在");
        }
    }

    private long tenant() {
        return experience.requireTenant("ai:experience:submit", "ai:agent:query");
    }

    private LambdaQueryWrapper<AiPersonalMethod> owned(long tenant) {
        return new LambdaQueryWrapper<AiPersonalMethod>().eq(AiPersonalMethod::getTenantId, tenant)
                .eq(AiPersonalMethod::getUserId, UserContext.getCurrentUserId());
    }

    private Method view(AiPersonalMethod row) {
        return new Method(row.getId(), row.getRunId(), row.getTitle(), row.getDescription(), row.getInstructions(),
                row.getFingerprint(), row.getCreateTime());
    }
}
