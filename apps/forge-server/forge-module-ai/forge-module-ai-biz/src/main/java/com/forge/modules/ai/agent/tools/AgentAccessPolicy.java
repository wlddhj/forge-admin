package com.forge.modules.ai.agent.tools;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.entity.AiAgentAccess;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiDocument;
import com.forge.modules.ai.enums.DocumentStatus;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 租户工具上限与个人知识库共用的读取规则。授权不缓存，执行时与本轮初始范围取交集。 */
@Component
@RequiredArgsConstructor
public class AgentAccessPolicy {
    private final AiAgentAccessMapper access;
    private final AiDocumentMapper documents;
    private final AiAgentTeamMemberMapper members;
    private final TenantProperties tenants;
    private final AssistantToolAccess identities;

    /** 工具线程使用固定身份和租户。teamId 为空表示独立 Agent。 */
    record Scope(long tenant, long agent, Long teamId, ToolExecutionContext caller,
                 List<String> codes, List<Long> documents, int revision, Map<String, String> approvals,
                 Long conversationId) {}

    /** 只写在租户白名单行，存储结构与个人文档及工具编码数组分离。 */
    public record Settings(Map<String, String> modes) {}

    /** 旧的空列表示原平台默认值。损坏的策略禁止回退为空配置。 */
    public Map<String, String> approvals(AiAgentAccess policy) {
        if (policy == null || policy.getApprovalJson() == null) return Map.of();
        return Map.copyOf(AgentJson.readCommand(policy.getApprovalJson(), Settings.class).modes());
    }

    /** 平台用户未选租户时允许读取静态目录，但不能计算个人可用性。 */
    Long selectedTenant() {
        if (Boolean.TRUE.equals(tenants.getEnable()) && TenantContextHolder.getTenantId() == null) return null;
        return TenantSkillScope.checkUser(tenants);
    }

    /** user 为零时只读取租户策略，调用方须先确认操作人和目标 Agent。 */
    public AiAgentAccess find(long tenant, long agent, long user) {
        var row = access.selectOne(new LambdaQueryWrapper<AiAgentAccess>().eq(AiAgentAccess::getTenantId, tenant)
                .eq(AiAgentAccess::getAgentId, agent).eq(AiAgentAccess::getUserId, user));
        if (row != null || user != 0 || access.allowsInheritedTools(agent) == 1) return row;
        // 全局配置也会被未来的新租户使用。合成版本 0 的空白名单，不预写租户数据，首次授权仍走唯一键插入。
        var empty = new AiAgentAccess();
        empty.setTenantId(tenant);
        empty.setAgentId(agent);
        empty.setUserId(0L);
        empty.setGrantsJson("[]");
        empty.setRevision(0);
        return empty;
    }

    /** 未设置策略时保留已有入口规则，持久化的空数组与缺省策略不能混用。 */
    public List<String> codes(AiAgentAccess policy) {
        return policy == null ? null : List.of(AgentJson.readCommand(policy.getGrantsJson(), String[].class));
    }

    /** 未主动选择的个人知识库始终为空。 */
    public List<Long> documentIds(AiAgentAccess knowledge) {
        return knowledge == null ? List.of() : List.of(AgentJson.readCommand(knowledge.getGrantsJson(), Long[].class));
    }

    /** 除租户拦截器外显式限定本人和可读状态，文档管理员也不能代他人绑定。 */
    public LambdaQueryWrapper<AiDocument> owned(long tenant, long user) {
        return new LambdaQueryWrapper<AiDocument>().eq(AiDocument::getTenantId, tenant)
                .eq(AiDocument::getUserId, user).eq(AiDocument::getStatus, DocumentStatus.COMPLETED.getCode());
    }

    /** 只读取仍可用文档的编号和名称，空白名单不可省略 IN 条件后继续查询。 */
    public List<AiDocument> available(long tenant, long user, Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return documents.selectList(owned(tenant, user).select(AiDocument::getId, AiDocument::getFileName)
                .in(AiDocument::getId, ids).orderByAsc(AiDocument::getId));
    }

    /** 在已选定的租户内对候选工具取交集。业务工具不接触个人文档与助手认证。 */
    Scope open(long agent, Long teamId, ToolExecutionContext caller, Set<String> candidates, Long conversationId) {
        long tenant = TenantSkillScope.current(tenants);
        // 从同一行同时取得白名单、策略和版本，避免并发更新时把旧审批套到新工具上。
        var row = find(tenant, agent, 0);
        var allowed = filter(tenant, agent, teamId, candidates, codes(row));
        List<Long> ids = List.of();
        if (caller.hasUser() && caller.source() == null && allowed.contains(DocumentSearchTool.CODE)) {
            var bound = documentIds(find(tenant, agent, caller.userId()));
            if (!bound.isEmpty() && canRead(caller)) {
                ids = available(tenant, caller.userId(), bound).stream().map(AiDocument::getId).toList();
            }
        }
        if (ids.isEmpty()) allowed = allowed.stream().filter(code -> !DocumentSearchTool.CODE.equals(code)).toList();
        return new Scope(tenant, agent, teamId, caller, allowed, ids, row == null ? 0 : row.getRevision(),
                approvals(row), conversationId);
    }

    /** 只认同一发起人会话内已经成功执行并完成的工具审批，审批人自身的授权不会传给发起人。 */
    boolean approved(Scope scope, String tool, String key) {
        return access.approvedTodo(scope.tenant(), scope.agent(), scope.caller().userId(), scope.conversationId(),
                tool, key) != null;
    }

    /** 每次调用或读回检查点前核对租户、白名单、成员和文档权限，禁止借旧目录继续读取。 */
    List<Long> check(Scope scope, String code, ToolExecutionContext caller) {
        if (scope.tenant() != TenantSkillScope.current(tenants)
                || !Objects.equals(scope.caller().userId(), caller.userId())
                || !scope.codes().contains(code)) {
            throw new BusinessException(403, "当前 Agent 无权调用该工具");
        }
        // 决策与执行之间可能已收紧策略。旧目录不得继续以原来的免审批或首次审批规则放行。
        var row = find(scope.tenant(), scope.agent(), 0);
        if (scope.revision() != (row == null ? 0 : row.getRevision())
                || filter(scope.tenant(), scope.agent(), scope.teamId(), Set.of(code), codes(row)).isEmpty()) {
            throw new BusinessException(403, "当前 Agent 无权调用该工具");
        }
        if (!DocumentSearchTool.CODE.equals(code)) return List.of();
        if (!canRead(scope.caller())) throw new BusinessException(403, "文档查询权限已失效");
        var bound = documentIds(find(scope.tenant(), scope.agent(), scope.caller().userId()));
        var allowed = scope.documents().stream().filter(bound::contains).toList();
        if (allowed.isEmpty()) throw new BusinessException(403, "知识库授权已失效");
        return allowed;
    }

    private List<String> filter(long tenant, long agent, Long teamId, Set<String> candidates, List<String> policy) {
        // MCP 必须逐个明确授权，默认继承及团队角色都不能打开外部访问。
        var allowed = candidates.stream().filter(c -> !c.startsWith("mcp_") || policy != null && teamId == null)
                .filter(c -> policy == null || policy.contains(c)).sorted().toList();
        if (teamId == null || allowed.isEmpty()) return allowed;
        var member = members.selectOne(new LambdaQueryWrapper<AiAgentTeamMember>()
                .eq(AiAgentTeamMember::getTenantId, tenant).eq(AiAgentTeamMember::getTeamId, teamId)
                .eq(AiAgentTeamMember::getAgentId, agent));
        if (member == null) return List.of();
        var role = TeamToolPolicy.read(member.getAllowedTools()).filter();
        return role == null ? allowed : allowed.stream().filter(role::contains).toList();
    }

    private boolean canRead(ToolExecutionContext caller) {
        if (!Objects.equals(caller.tenantId(), TenantContextHolder.getTenantId())) return false;
        try {
            return identities.asCaller(caller, () -> {
                var auth = SecurityHelper.getAuthentication();
                return auth != null && auth.getAuthorities().stream().map(a -> a.getAuthority()).toList()
                        .containsAll(List.of("ai:document:query", "ai:agent:knowledge"));
            });
        } catch (BusinessException denied) {
            if (!Integer.valueOf(403).equals(denied.getCode())) throw denied;
            return false;
        }
    }
}
