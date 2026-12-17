package com.forge.modules.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiTenantSkillBinding;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/** 租户绑定独立于全局配置和成员子表，按租户、团队、Agent 三元组定位。 */
@Service
@RequiredArgsConstructor
public class AiTenantSkillBindingService {
    private final AiAgentConfigMapper agents;
    private final AiAgentTeamMapper teams;
    private final AiAgentTeamMemberMapper members;
    private final AiTenantSkillBindingMapper bindings;
    private final TenantSkillCatalog catalog;
    private final TenantProperties tenants;
    private final ObjectMapper json;

    /** 校验目标归属后返回有序引用及可选目录。不通过继承状态泄露未分发的平台正文。 */
    @Transactional(readOnly = true)
    public SkillDtos.Directory get(long teamId, long agentId) {
        long tenant = TenantSkillScope.checkUser(tenants);
        requireTarget(tenant, teamId, agentId, false);
        var row = find(tenant, teamId, agentId, false);
        return new SkillDtos.Directory(inherited(teamId, row), refs(row), catalog.available(), AgentSkillUpdateRequest.LIMIT);
    }

    /** 正式发布前锁住已试点的显式版本和绑定，防止并发撤权或改绑，不重复改写绑定记录。 */
    @Transactional(rollbackFor = Exception.class)
    public void requireExplicit(long agentId, List<String> expected) {
        long tenant = TenantSkillScope.checkUser(tenants);
        requireTarget(tenant, 0, agentId, true);
        catalog.resolve(expected, false, true);
        var row = find(tenant, 0, agentId, true);
        if (inherited(0, row) || !refs(row).equals(expected)) throw conflict();
    }

    /** 首次写入依靠唯一键和目标行锁，后续写入还要比较旧绑定及其继承状态。 */
    @Transactional(rollbackFor = Exception.class)
    public void update(long teamId, long agentId, SkillDtos.Selection selection) {
        long tenant = TenantSkillScope.checkUser(tenants);
        if (selection.inherit() && (teamId != 0 || !selection.bindings().isEmpty())) {
            throw new BusinessException("仅独立 Agent 可恢复平台默认，恢复时请清空所选版本");
        }
        requireTarget(tenant, teamId, agentId, true);
        catalog.resolve(selection.bindings(), false, true);
        var row = find(tenant, teamId, agentId, true);
        if (inherited(teamId, row) != selection.expectedInherited() || !refs(row).equals(selection.expected())) {
            throw conflict();
        }
        String value = selection.inherit() ? null : json.writeValueAsString(selection.bindings());
        long user = UserContext.getCurrentUserId();
        if (row == null) {
            var created = new AiTenantSkillBinding();
            created.setTenantId(tenant);
            created.setAgentId(agentId);
            created.setTeamId(teamId);
            created.setBindings(value);
            created.setCreateBy(user);
            created.setUpdateBy(user);
            try {
                bindings.insert(created);
            } catch (DuplicateKeyException concurrent) {
                throw conflict();
            }
        } else {
            if (bindings.update(null, new LambdaUpdateWrapper<AiTenantSkillBinding>()
                    .eq(AiTenantSkillBinding::getId, row.getId()).eq(AiTenantSkillBinding::getTenantId, tenant)
                    .set(AiTenantSkillBinding::getBindings, value).set(AiTenantSkillBinding::getUpdateBy, user)) != 1) {
                throw conflict();
            }
        }
    }

    private BusinessException conflict() {
        return new BusinessException(409, "租户技能绑定已变化，请刷新后重试");
    }

    private boolean inherited(long teamId, AiTenantSkillBinding row) {
        return teamId == 0 && (row == null || row.getBindings() == null);
    }

    private List<String> refs(AiTenantSkillBinding row) {
        return row == null || row.getBindings() == null ? List.of() : catalog.read(row.getBindings());
    }

    private AiTenantSkillBinding find(long tenant, long teamId, long agentId, boolean lock) {
        var query = new LambdaQueryWrapper<AiTenantSkillBinding>().eq(AiTenantSkillBinding::getTenantId, tenant)
                .eq(AiTenantSkillBinding::getTeamId, teamId).eq(AiTenantSkillBinding::getAgentId, agentId);
        if (lock) query.last("FOR UPDATE");
        return bindings.selectOne(query);
    }

    /** 团队编辑与技能更新共用团队行锁。不能向不存在的角色或其他租户团队植入绑定。 */
    private void requireTarget(long tenant, long teamId, long agentId, boolean lock) {
        if (teamId < 0 || agentId < 0 || teamId == 0 && agentId == 0) throw new BusinessException("绑定目标无效");
        if (teamId > 0) {
            var query = new LambdaQueryWrapper<AiAgentTeam>().eq(AiAgentTeam::getId, teamId)
                    .eq(AiAgentTeam::getTenantId, tenant);
            if (lock) query.last("FOR UPDATE");
            if (teams.selectOne(query) == null) throw new BusinessException(404, "团队不存在");
            if (agentId == 0) return;
            if (!members.exists(new LambdaQueryWrapper<AiAgentTeamMember>()
                    .eq(AiAgentTeamMember::getTenantId, tenant).eq(AiAgentTeamMember::getTeamId, teamId)
                    .eq(AiAgentTeamMember::getAgentId, agentId))) throw new BusinessException(404, "团队成员不存在");
        }
        var query = new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getId, agentId);
        var agent = agents.selectOne(query);
        if (agent == null || teamId != 0 && !AiAgentConfig.MODE_LEGACY.equals(agent.getExecutionMode())) {
            throw new BusinessException(404, "Agent 不存在或不支持团队协作");
        }
        if (teamId == 0) AgentSkillCatalog.bindings(agent);
    }
}
