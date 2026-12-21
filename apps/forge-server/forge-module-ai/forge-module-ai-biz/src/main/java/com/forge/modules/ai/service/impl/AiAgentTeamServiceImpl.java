package com.forge.modules.ai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.TeamToolPolicy;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.dto.team.TeamMemberItem;
import com.forge.modules.ai.dto.team.TeamResponse;
import com.forge.modules.ai.dto.team.TeamSaveRequest;
import com.forge.modules.ai.dto.team.TeamToolMode;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiTenantSkillBinding;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.service.AiAgentTeamService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 管理团队成员与可配置的通用工具范围。 */
@Service
@RequiredArgsConstructor
public class AiAgentTeamServiceImpl implements AiAgentTeamService {

    private final AiAgentTeamMapper teamMapper;
    private final AiAgentTeamMemberMapper memberMapper;
    private final AiAgentConfigMapper agentConfigMapper;
    private final ToolRegistry toolRegistry;
    private final AiTenantSkillBindingMapper skillBindings;
    private final TenantProperties tenants;

    @Override
    public List<TeamResponse> list(Integer status) {
        List<AiAgentTeam> teams = teamMapper.selectList(new LambdaQueryWrapper<AiAgentTeam>()
                .eq(status != null, AiAgentTeam::getStatus, status)
                .orderByAsc(AiAgentTeam::getId));
        if (teams.isEmpty()) {
            return List.of();
        }
        List<Long> teamIds = teams.stream().map(AiAgentTeam::getId).toList();
        Map<Long, List<AiAgentTeamMember>> membersByTeam = memberMapper.selectList(
                        new LambdaQueryWrapper<AiAgentTeamMember>()
                                .in(AiAgentTeamMember::getTeamId, teamIds)
                                .orderByAsc(AiAgentTeamMember::getSortOrder))
                .stream().collect(Collectors.groupingBy(AiAgentTeamMember::getTeamId));
        Map<Long, AiAgentConfig> agents = loadAgents(membersByTeam.values().stream()
                .flatMap(List::stream).toList());
        return teams.stream().map(t -> toResponse(t,
                membersByTeam.getOrDefault(t.getId(), List.of()), agents)).toList();
    }

    @Override
    public TeamResponse get(Long id) {
        AiAgentTeam team = teamMapper.selectById(id);
        if (team == null) {
            throw new BusinessException("团队不存在");
        }
        List<AiAgentTeamMember> members = memberMapper.selectList(
                new LambdaQueryWrapper<AiAgentTeamMember>()
                        .eq(AiAgentTeamMember::getTeamId, id)
                        .orderByAsc(AiAgentTeamMember::getSortOrder));
        return toResponse(team, members, loadAgents(members));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void add(TeamSaveRequest request) {
        checkCodeUnique(null, request.getTeamCode());
        validateMembers(request.getMembers());
        AiAgentTeam team = new AiAgentTeam();
        copy(team, request);
        teamMapper.insert(team);
        insertMembers(team.getId(), request.getMembers());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(Long id, TeamSaveRequest request) {
        // 串行化同一团队的全量成员更新，策略校验和成员替换使用同一份已锁定配置。
        AiAgentTeam existing = teamMapper.selectOne(new LambdaQueryWrapper<AiAgentTeam>()
                .eq(AiAgentTeam::getId, id).last("FOR UPDATE"));
        if (existing == null) {
            throw new BusinessException("团队不存在");
        }
        checkCodeUnique(id, request.getTeamCode());
        requireExplicitRepairs(id, request.getMembers());
        validateMembers(request.getMembers());
        // 子表会整体重建，按稳定 Agent 编号只清除离队角色，避免再次入队时自动继承旧技能。
        var keep = new ArrayList<>(request.getMembers().stream().map(TeamMemberItem::getAgentId).toList());
        keep.add(0L);
        clearBindings(id, keep);
        copy(existing, request);
        teamMapper.updateById(existing);
        memberMapper.delete(new LambdaQueryWrapper<AiAgentTeamMember>()
                .eq(AiAgentTeamMember::getTeamId, id));
        insertMembers(id, request.getMembers());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(List<Long> ids) {
        for (Long id : ids) {
            var target = teamMapper.selectOne(new LambdaQueryWrapper<AiAgentTeam>()
                    .eq(AiAgentTeam::getTenantId, TenantSkillScope.current(tenants))
                    .eq(AiAgentTeam::getId, id).last("FOR UPDATE"));
            if (target == null) throw new BusinessException("团队不存在");
            clearBindings(id, List.of());
            memberMapper.delete(new LambdaQueryWrapper<AiAgentTeamMember>()
                    .eq(AiAgentTeamMember::getTeamId, id));
            teamMapper.deleteById(id);
        }
    }

    @Override
    public AiAgentTeam getEnabledByCode(String teamCode) {
        AiAgentTeam team = teamMapper.selectOne(new LambdaQueryWrapper<AiAgentTeam>()
                .eq(AiAgentTeam::getTeamCode, teamCode)
                .eq(AiAgentTeam::getStatus, 1)
                .last("LIMIT 1"));
        if (team == null) {
            throw new BusinessException("Agent 团队不存在或未启用: " + teamCode);
        }
        return team;
    }

    @Override
    public List<AiAgentTeamMember> loadEnabledMembers(Long teamId) {
        List<AiAgentTeamMember> members = memberMapper.selectList(
                new LambdaQueryWrapper<AiAgentTeamMember>()
                        .eq(AiAgentTeamMember::getTeamId, teamId)
                        .orderByAsc(AiAgentTeamMember::getSortOrder));
        if (members.isEmpty()) {
            throw new BusinessException("团队没有配置成员，无法执行协作");
        }
        var agents = loadAgents(members);
        for (AiAgentTeamMember member : members) {
            requireTeamAgent(agents.get(member.getAgentId()), member.getAgentId());
            TeamToolPolicy.read(member.getAllowedTools());
        }
        return members;
    }

    // ========== 内部 ==========

    /** 随团队变更清理绑定。零对应主管，删除整个团队时一并清理。 */
    private void clearBindings(Long id, List<Long> keep) {
        skillBindings.update(null, new LambdaUpdateWrapper<AiTenantSkillBinding>()
                .eq(AiTenantSkillBinding::getTenantId, TenantSkillScope.current(tenants))
                .eq(AiTenantSkillBinding::getTeamId, id)
                .notIn(!keep.isEmpty(), AiTenantSkillBinding::getAgentId, keep)
                .set(AiTenantSkillBinding::getBindings, null)
                .set(AiTenantSkillBinding::getUpdateBy, UserContext.getCurrentUserId()));
    }

    private void checkCodeUnique(Long excludeId, String teamCode) {
        AiAgentTeam existing = teamMapper.selectOne(new LambdaQueryWrapper<AiAgentTeam>()
                .eq(AiAgentTeam::getTeamCode, teamCode)
                .last("LIMIT 1"));
        if (existing != null && !existing.getId().equals(excludeId)) {
            throw new BusinessException("团队编码已存在: " + teamCode);
        }
    }

    private void validateMembers(List<TeamMemberItem> members) {
        Set<Long> agentIds = new HashSet<>();
        Set<String> toolCodes = toolRegistry.registeredLegacyTools().stream()
                .map(AgentTool::name).collect(Collectors.toSet());
        for (TeamMemberItem member : members) {
            if (member.getAgentId() == null) {
                throw new BusinessException("成员必须选择 Agent");
            }
            if (member.getMemberRole() == null || member.getMemberRole().isBlank()) {
                throw new BusinessException("成员职责描述不能为空");
            }
            if (!agentIds.add(member.getAgentId())) {
                throw new BusinessException("同一 Agent 不允许重复加入团队");
            }
            requireTeamAgent(agentConfigMapper.selectById(member.getAgentId()), member.getAgentId());
            if (member.getToolMode() == null && member.getToolPolicyError() != null) {
                throw new BusinessException("请先修复成员的工具策略");
            }
            var policy = TeamToolPolicy.fromRequest(member.getToolMode(), member.getAllowedTools());
            if (!toolCodes.containsAll(policy.codes())) {
                throw new BusinessException("成员工具范围包含未注册的通用工具");
            }
        }
    }

    /** 旧客户端缺少模式字段时，禁止把禁用或损坏的策略覆盖为继承。 */
    private void requireExplicitRepairs(Long teamId, List<TeamMemberItem> requested) {
        var existing = memberMapper.selectList(new LambdaQueryWrapper<AiAgentTeamMember>()
                .eq(AiAgentTeamMember::getTeamId, teamId)).stream()
                .collect(Collectors.toMap(AiAgentTeamMember::getAgentId, Function.identity()));
        for (TeamMemberItem item : requested) {
            var member = existing.get(item.getAgentId());
            if (item.getToolMode() == null && member != null
                    && TeamToolPolicy.read(member.getAllowedTools()).mode() == TeamToolMode.NONE) {
                throw new BusinessException("请明确选择成员的工具策略");
            }
        }
    }

    private void requireTeamAgent(AiAgentConfig agent, Long id) {
        if (agent == null || !Integer.valueOf(1).equals(agent.getStatus())
                || !AiAgentConfig.MODE_LEGACY.equals(agent.getExecutionMode())) {
            throw new BusinessException("成员必须引用已启用的通用 Agent: " + id);
        }
    }

    private void copy(AiAgentTeam team, TeamSaveRequest request) {
        // 旧页面保存时不会带分工字段，不能在重建成员的同时无声取消接收限制。
        if (request.getTaskPlan() == null && !TeamTaskPlan.read(team).rules().isEmpty()) {
            throw new BusinessException("当前团队已配置结构化分工，请刷新页面后重新编辑");
        }
        var plan = TeamTaskPlan.validate(request.getTaskPlan(),
                request.getMembers().stream().map(TeamMemberItem::getAgentId).toList(), request.getMaxRounds());
        // 空规则显式写回，避免 updateById 跳过 null 后仍保留已关闭的交接授权。
        team.setTaskPlan(AgentJson.write(plan));
        team.setTeamCode(request.getTeamCode());
        team.setTeamName(request.getTeamName());
        team.setDescription(request.getDescription());
        team.setSupervisorPrompt(request.getSupervisorPrompt());
        team.setModelBindings(request.getModelBindings());
        team.setMaxRounds(request.getMaxRounds());
        team.setStatus(request.getStatus() == null ? 1 : request.getStatus());
        team.setRemark(request.getRemark());
    }

    private void insertMembers(Long teamId, List<TeamMemberItem> members) {
        int sort = 0;
        for (TeamMemberItem item : members) {
            AiAgentTeamMember member = new AiAgentTeamMember();
            member.setTeamId(teamId);
            member.setAgentId(item.getAgentId());
            member.setMemberRole(item.getMemberRole());
            member.setAllowedTools(TeamToolPolicy.fromRequest(item.getToolMode(), item.getAllowedTools()).write());
            member.setMaxSteps(item.getMaxSteps());
            member.setSortOrder(item.getSortOrder() == null ? sort : item.getSortOrder());
            memberMapper.insert(member);
            sort++;
        }
    }

    private Map<Long, AiAgentConfig> loadAgents(List<AiAgentTeamMember> members) {
        if (members.isEmpty()) {
            return Map.of();
        }
        List<Long> agentIds = members.stream().map(AiAgentTeamMember::getAgentId).distinct().toList();
        return agentConfigMapper.selectBatchIds(agentIds).stream()
                .collect(Collectors.toMap(AiAgentConfig::getId, Function.identity()));
    }

    private TeamResponse toResponse(AiAgentTeam team, List<AiAgentTeamMember> members,
                                    Map<Long, AiAgentConfig> agents) {
        TeamResponse response = new TeamResponse();
        response.setId(team.getId());
        response.setTeamCode(team.getTeamCode());
        response.setTeamName(team.getTeamName());
        response.setDescription(team.getDescription());
        response.setSupervisorPrompt(team.getSupervisorPrompt());
        response.setModelBindings(team.getModelBindings());
        response.setTaskPlan(TeamTaskPlan.read(team).rules());
        response.setMaxRounds(team.getMaxRounds());
        response.setStatus(team.getStatus());
        response.setRemark(team.getRemark());
        response.setCreateTime(team.getCreateTime());
        List<TeamMemberItem> items = new ArrayList<>();
        for (AiAgentTeamMember member : members) {
            TeamMemberItem item = new TeamMemberItem();
            item.setAgentId(member.getAgentId());
            AiAgentConfig agent = agents.get(member.getAgentId());
            if (agent != null) {
                item.setAgentCode(agent.getAgentCode());
                item.setAgentName(agent.getAgentName());
            }
            item.setMemberRole(member.getMemberRole());
            // 无法解释的策略在编辑页保留错误态，防止保存时变成继承。
            try {
                var policy = TeamToolPolicy.read(member.getAllowedTools());
                item.setToolMode(policy.mode());
                item.setAllowedTools(policy.codes());
            } catch (BusinessException invalid) {
                item.setToolPolicyError(invalid.getMessage());
            }
            item.setMaxSteps(member.getMaxSteps());
            item.setSortOrder(member.getSortOrder());
            items.add(item);
        }
        response.setMembers(items);
        return response;
    }
}
