package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.function.Supplier;

/** 在助手及工具线程内恢复真实发起人，确保业务查询使用其当前权限和本轮租户。 */
@Component
@RequiredArgsConstructor
public class AssistantToolAccess {

    private final AgentTaskActor actor;
    private final TenantProperties tenants;

    /** 在限定的租户上下文执行查询，退出时恢复线程原有的认证、用户和租户。 */
    public <T> T asCaller(ToolExecutionContext scope, Supplier<T> action) {
        return withIdentity(scope, "ai:agent:run", action);
    }

    /** 对话审批用最新身份复核查询资格，办理动作还要分别检查权限。已失去执行权限时仍可驳回。 */
    public <T> T asChatApprover(ToolExecutionContext scope, Supplier<T> action) {
        return withIdentity(scope, "ai:agent:query", action);
    }

    private <T> T withIdentity(ToolExecutionContext scope, String required, Supplier<T> action) {
        Long tenantId = TenantContextHolder.getTenantId();
        boolean ignoreTenant = TenantContextHolder.isIgnore();
        if (scope == null || !scope.hasUser() || !Objects.equals(scope.tenantId(), tenantId)
                || Boolean.TRUE.equals(tenants.getEnable()) && (tenantId == null || ignoreTenant)) {
            throw new BusinessException(403, "通用助手的个人查询需要有效用户和租户");
        }
        var previousSecurity = SecurityContextHolder.getContext();
        var previousUser = UserContext.get();
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        UserContext.clear();
        TenantContextHolder.setIgnore(false);
        try {
            actor.restore(scope.userId(), scope.tenantId());
            // 入口权限可能在对话开始后撤回，专用工具按恢复后的权限判断。
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || auth.getAuthorities().stream()
                    .noneMatch(authority -> required.equals(authority.getAuthority()))) {
                throw new BusinessException(403, "ai:agent:run".equals(required)
                        ? "发起人已无 Agent 执行权限" : "发起人已无对话查询权限");
            }
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previousSecurity);
            if (previousUser == null) {
                UserContext.clear();
            } else {
                UserContext.set(previousUser);
            }
            TenantContextHolder.setTenantId(tenantId);
            TenantContextHolder.setIgnore(ignoreTenant);
        }
    }
}
