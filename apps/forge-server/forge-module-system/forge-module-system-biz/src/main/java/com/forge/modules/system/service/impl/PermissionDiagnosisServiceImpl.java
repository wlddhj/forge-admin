package com.forge.modules.system.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.permission.DeptDataPermissionRule;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.system.dto.user.PermissionDiagnosisResponse;
import com.forge.modules.system.dto.user.PermissionDiagnosisResponse.Role;
import com.forge.modules.system.dto.user.PermissionDiagnosisResponse.Source;
import com.forge.modules.system.dto.user.PermissionSource;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.PermissionAudit;
import com.forge.modules.system.service.PermissionDiagnosisService;
import com.forge.modules.system.service.PermissionMenuPolicy;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Set;

/** 以目标用户的数据库授权为准，只构造局部上下文，绝不替换线程上的操作者或写回认证缓存。 */
@Service
@RequiredArgsConstructor
public class PermissionDiagnosisServiceImpl implements PermissionDiagnosisService {
    private final AdminAccess access;
    private final SysUserMapper users;
    private final SysRoleMapper roles;
    private final UserAuthCacheService auth;
    private final PermissionMenuPolicy policy;
    private final PermissionAudit audit;

    @Override
    @Transactional(readOnly = true)
    public PermissionDiagnosisResponse diagnose(Long id) {
        if (!SecurityHelper.isAdmin()) throw new BusinessException(403, "仅管理员可诊断用户权限");
        var user = access.managedUser(id, false);
        if (UserContext.isPlatformAccount(user.getAccountType())) AdminAccess.requirePlatform();

        // 诊断复用登录的有效角色、套餐过滤和数据范围解析。停用账号可以排查配置，但不会获得任何有效权限。
        var fresh = auth.loadFresh(user);
        boolean enabled = Integer.valueOf(1).equals(user.getStatus());
        var target = new UserContext();
        target.setAccountType(fresh.getAccountType());
        target.setRoles(fresh.getRoles());
        target.setDeptId(fresh.getDeptId());
        target.setMaxDataScope(fresh.getMaxDataScope());
        var scopes = new HashMap<Long, String>();
        fresh.getRoles().forEach(role -> scopes.put(role.getRoleId(), role.getDataScope().getValue()));
        var ids = users.selectRoleIdsByUserId(id);
        var bindings = ids.isEmpty() ? List.<Role>of() : roles.selectByIds(ids).stream()
                .map(role -> new Role(role.getId(), role.getRoleName(), role.getRoleCode(),
                        scopes.containsKey(role.getId()), scopes.get(role.getId()))).toList();
        Set<String> granted = enabled ? Set.copyOf(fresh.getPermissionCodes()) : Set.of();
        var boundary = policy.resolve(user);
        var sources = users.selectPermissionSources(id).stream()
                .map(row -> new Source(row.roleId(), row.menuId(), row.menuName(), row.permission(),
                        restriction(row, enabled, scopes.keySet(), boundary, granted))).toList();
        return new PermissionDiagnosisResponse(id, user.getUsername(), user.getTenantId(), user.getAccountType(),
                enabled, enabled && target.isPlatformAdmin(), enabled && target.isTenantAdmin(),
                target.hasRole(UserContext.TENANT_ADMIN_ROLE), enabled ? fresh.getMaxDataScope().getValue() : null,
                enabled ? DeptDataPermissionRule.visibleDepartments(target) : List.of(),
                bindings, granted.stream().sorted().toList(), sources);
    }

    /** 一个权限码可能来自多个菜单，不能因为另一条来源生效就把本条也标为生效。 */
    private String restriction(PermissionSource row, boolean enabled, Set<Long> active,
                               PermissionMenuPolicy.Boundary boundary, Set<String> granted) {
        if (!enabled) return "账号已停用";
        if (!active.contains(row.roleId())) return "角色已停用";
        if (!Integer.valueOf(1).equals(row.menuStatus())) return "菜单已停用";
        if (boundary.allowed() != null && !boundary.allowed().contains(row.menuId())) return "租户套餐未包含";
        if (boundary.excluded().contains(row.menuId())) return "插件未启用";
        return granted.contains(row.permission()) ? null : "未进入有效授权";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retireLegacy(Long id, boolean expectedTenantAdminRole) {
        AdminAccess.requirePlatform();
        var user = access.managedUser(id, true);
        boolean hasAdminRole = users.selectRoleCodesByUserId(id).stream()
                .anyMatch(UserContext.TENANT_ADMIN_ROLE::equalsIgnoreCase);
        if (!Integer.valueOf(1).equals(user.getAccountType()) || expectedTenantAdminRole != hasAdminRole) {
            throw new BusinessException(409, "账号身份已变化，请刷新诊断后重新确认");
        }
        // 只允许单向 1 → 0。保持原有成员关系，不新增角色，不用整个用户表单覆盖同期修改。
        var before = PermissionAudit.account(user);
        int changed = users.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, id).eq(SysUser::getAccountType, 1).set(SysUser::getAccountType, 0));
        if (changed != 1) throw new BusinessException(409, "账号身份已变化，请刷新诊断后重新确认");
        user.setAccountType(0);
        audit.accountChange(id, before, PermissionAudit.account(user));
        auth.evictUser(user.getTenantId(), user.getUsername());
        auth.evictUserMenu(id);
    }
}
