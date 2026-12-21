package com.forge.modules.ai.agent;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** 主管只决定本轮分派，成员之间可交接的方向和交付要求由团队配置决定。空计划兼容原团队。 */
public record TeamTaskPlan(List<TeamTaskRule> rules) {
    public static final TeamTaskPlan OFF = new TeamTaskPlan(List.of());

    /** 在保存、开始运行和审批恢复时统一检查。最后一次主管调度只能收束，需为其保留一轮。 */
    public static TeamTaskPlan validate(List<TeamTaskRule> requested, List<Long> members, Integer maxRounds) {
        if (requested == null || requested.isEmpty()) return OFF;
        if (maxRounds == null || maxRounds < 2 || maxRounds > 30) {
            throw new BusinessException("结构化分工的调度轮次上限须在 2 至 30 之间");
        }
        var remaining = new HashSet<>(members);
        if (remaining.size() != members.size() || requested.size() != members.size()) {
            throw new BusinessException("请为每位成员分别设置一项交付要求");
        }
        var normalized = new ArrayList<TeamTaskRule>();
        for (var rule : requested) {
            if (rule == null || rule.agentId() == null || !remaining.remove(rule.agentId())) {
                throw new BusinessException("分工包含重复成员或非本团队成员");
            }
            if (rule.deliverable() == null || rule.deliverable().isBlank() || rule.deliverable().length() > 100
                    || rule.deliverable().chars().anyMatch(Character::isISOControl)) {
                throw new BusinessException("请用 1 至 100 个字符填写单行交付要求");
            }
            var inputs = rule.inputAgentIds();
            if (inputs == null || inputs.size() > 4 || inputs.stream().anyMatch(Objects::isNull)
                    || new HashSet<>(inputs).size() != inputs.size() || inputs.contains(rule.agentId())
                    || !members.containsAll(inputs)) {
                throw new BusinessException("每位成员最多接收 4 位其他团队成员的交付，来源不能重复");
            }
            normalized.add(new TeamTaskRule(rule.agentId(), rule.deliverable().strip(), List.copyOf(inputs)));
        }
        // 分层消去前置条件。整层结束才释放依赖，同批并行成员不能消费彼此尚未形成的汇报。
        var ready = new HashSet<Long>();
        int depth = 0;
        while (ready.size() < normalized.size()) {
            var next = normalized.stream().filter(rule -> ready.containsAll(rule.inputAgentIds()))
                    .map(TeamTaskRule::agentId).toList();
            if (!ready.addAll(next)) throw new BusinessException("成员交接存在循环依赖，请调整接收来源");
            depth++;
        }
        if (depth >= maxRounds) throw new BusinessException("当前分工至少需要 " + (depth + 1) + " 轮调度，含最终总结");
        return new TeamTaskPlan(List.copyOf(normalized));
    }

    /** 严格解码，损坏的交接配置不能静默退回无约束的调度。 */
    public static TeamTaskPlan read(AiAgentTeam team) {
        if (team.getTaskPlan() == null) return OFF;
        try {
            var plan = AgentJson.readCommand(team.getTaskPlan(), TeamTaskPlan.class);
            return new TeamTaskPlan(List.copyOf(plan.rules()));
        } catch (RuntimeException invalid) {
            throw new BusinessException("团队分工配置无效，请重新设置交接规则");
        }
    }

    /** 按本次实际团队校验，不能凭配置中的编号加载其他成员。 */
    public static TeamTaskPlan open(AiAgentTeam team, List<AiAgentTeamMember> members) {
        return validate(read(team).rules(), members.stream().map(AiAgentTeamMember::getAgentId).toList(), team.getMaxRounds());
    }

    /** 仅保存配置指纹。团队更新会重建成员行，移除后重新加入也不能继续使用旧的交接关系。 */
    public String version(List<AiAgentTeamMember> members) {
        if (rules.isEmpty()) return "";
        var positions = members.stream().sorted(Comparator.comparing(AiAgentTeamMember::getAgentId))
                .map(member -> List.of(member.getAgentId(), Objects.toString(member.getId(), ""),
                        member.getMemberRole(), Objects.toString(member.getAllowedTools(), ""))).toList();
        return DigestUtil.sha256Hex(AgentJson.write(List.of(rules, positions)));
    }

    /** 交付要求始终来自已验证的团队计划。 */
    public TeamTaskRule rule(long agentId) {
        return rules.stream().filter(rule -> rule.agentId() == agentId).findFirst()
                .orElseThrow(() -> new BusinessException("未找到当前成员的交接规则"));
    }
}
