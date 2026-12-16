package com.forge.modules.ai.agent.task;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** 为长任务和审批恢复加载发起人的当前身份。只跨租户读取归属的单个用户。 */
@Component
@RequiredArgsConstructor
public class AgentTaskActor {
    private final SysUserService users;
    private final UserAuthCacheService auth;
    private final TenantProperties tenants;

    /** 从账户所属租户加载权限，再回到任务的业务租户。调用方在 finally 清理上下文。 */
    public void restore(Long userId, Long taskTenantId) {
        if (userId == null || userId <= 0) throw new BusinessException(403, "缺少原发起人身份");
        SysUser user;
        TenantContextHolder.setIgnore(true);
        try {
            user = users.getById(userId);
        } finally {
            TenantContextHolder.setIgnore(false);
        }
        boolean tenantEnabled = Boolean.TRUE.equals(tenants.getEnable());
        if (user == null || !Integer.valueOf(1).equals(user.getStatus()) || (tenantEnabled
                && !UserContext.isPlatformAccount(user.getAccountType()) && !Objects.equals(user.getTenantId(), taskTenantId))) {
            throw new BusinessException(403, "发起人已无后台任务执行权限");
        }

        try {
            TenantContextHolder.setTenantId(user.getTenantId());
            var identity = auth.loadFresh(user);
            var context = new UserContext();
            context.setUserId(identity.getUserId());
            context.setTenantId(identity.getTenantId());
            context.setUsername(identity.getUsername());
            context.setNickname(identity.getNickname());
            context.setDeptId(identity.getDeptId());
            context.setAccountType(identity.getAccountType());
            context.setRoles(identity.getRoles());
            context.setMaxDataScope(identity.getMaxDataScope());
            UserContext.set(context);
            var authorities = identity.getPermissionCodes().stream().map(SimpleGrantedAuthority::new).toList();
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(identity.getUsername(), null, authorities));
        } finally {
            TenantContextHolder.setTenantId(taskTenantId);
        }
    }

    /** 恢复发起人并复核原入口权限。仅在调用方持有任务租户和用户标识时使用。 */
    public void restore(Long userId, Long taskTenantId, String permission) {
        restore(userId, taskTenantId);
        if (SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .noneMatch(authority -> permission.equals(authority.getAuthority()))) {
            throw new BusinessException(403, "发起人已无 Agent 执行权限");
        }
    }
}
