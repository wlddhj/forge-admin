package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiSkillGrant;
import com.forge.modules.ai.entity.AiSkillVersion;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 平台只分发指定发布版。授权不会生成租户副本、修改绑定或给用户授予工具权限。 */
@Service
@RequiredArgsConstructor
public class AiSkillGrantService {
    private final AiSkillMapper skills;
    private final AiSkillVersionMapper versions;
    private final AiSkillGrantMapper grants;
    private final TenantApi tenants;

    private long operator() {
        var user = UserContext.get();
        if (user == null || !user.isPlatformAdmin() || user.getUserId() == null || user.getUserId() <= 0) {
            throw new BusinessException(403, "仅平台管理员可分发平台技能");
        }
        return user.getUserId();
    }

    /** 仅列出本版本的被授权租户。失效的租户仍可撤销授权。 */
    public List<SkillDtos.Grantee> list(long id, String ref) {
        operator();
        version(id, ref, false);
        return grants.grantedTenants(ref).stream().map(tenant ->
                new SkillDtos.Grantee(tenant, tenants.getTenantName(tenant))).toList();
    }

    /** 在发布行锁内串行化授权和撤销。撤销保留历史，恢复审批时须再次验证授权。 */
    @Transactional(rollbackFor = Exception.class)
    public void change(long id, String ref, SkillDtos.Distribution request) {
        long actor = operator();
        long tenant = request.tenantId();
        if (request.granted()) tenants.validTenant(tenant);
        var version = version(id, ref, true);
        if (request.granted()) {
            if (!"ACTIVE".equals(version.getState())) throw new BusinessException("仅可分发可绑定版本");
            AgentSkillCatalog.published(version);
        }
        AgentApprovalQueue.withTenant(tenant, () -> {
            var current = grants.selectOne(new LambdaQueryWrapper<AiSkillGrant>()
                    .eq(AiSkillGrant::getTenantId, tenant).eq(AiSkillGrant::getSkillRef, ref)
                    .eq(AiSkillGrant::getGranted, true).last("FOR UPDATE"));
            if ((current != null) == request.granted()) throw new BusinessException(409, "授权已变化，请刷新");
            if (request.granted()) {
                var grant = new AiSkillGrant();
                grant.setTenantId(tenant);
                grant.setSkillRef(ref);
                grant.setGranted(true);
                grant.setCreateBy(actor);
                grant.setUpdateBy(actor);
                grants.insert(grant);
            } else {
                int changed = grants.update(null, new LambdaUpdateWrapper<AiSkillGrant>()
                        .eq(AiSkillGrant::getTenantId, tenant).eq(AiSkillGrant::getId, current.getId())
                        .eq(AiSkillGrant::getGranted, true)
                        .set(AiSkillGrant::getGranted, false).set(AiSkillGrant::getUpdateBy, actor));
                if (changed != 1) throw new BusinessException(409, "授权已变化，请刷新");
            }
            return null;
        });
    }

    private AiSkillVersion version(long id, String ref, boolean lock) {
        var skill = skills.selectById(id);
        if (skill == null) throw new BusinessException(404, "技能不存在");
        var query = new LambdaQueryWrapper<AiSkillVersion>().eq(AiSkillVersion::getSkillCode, skill.getSkillCode())
                .eq(AiSkillVersion::getSkillRef, ref);
        if (lock) query.last("FOR UPDATE");
        var row = versions.selectOne(query);
        if (row == null || !row.getSkillRef().equals(ref)) throw new BusinessException(404, "技能版本不存在");
        return row;
    }
}
