package com.forge.modules.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.entity.SysRole;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.entity.SysUserRole;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysUserRoleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * 管理员账号和角色的写入边界。接口权限码控制能否执行操作，这里额外校验授权对象与操作租户。
 * 角色定义是平台共享数据，成员关系属于当前租户。
 */
@Component
@RequiredArgsConstructor
public class AdminAccess {

    private final TenantProperties tenants;
    private final SysRoleMapper roles;
    private final SysUserRoleMapper assignments;

    /** 进入跨租户的管理操作前检查平台身份。不得以菜单权限或 SUPER_ADMIN 角色代替。 */
    public static void requirePlatform() {
        Long userId = UserContext.getCurrentUserId();
        if (userId == null || userId <= 0 || !SecurityHelper.isPlatformAdmin()) {
            throw new BusinessException(403, "仅平台管理员可执行此操作");
        }
    }

    /** 取本次操作所在租户，平台超管切换后不使用登录账号的归属租户写入数据。 */
    public long tenant() {
        var actor = UserContext.get();
        if (actor == null || actor.getUserId() == null || actor.getUserId() <= 0) {
            throw new BusinessException(403, "缺少用户管理身份");
        }
        if (!Boolean.TRUE.equals(tenants.getEnable())) return 1L;
        var tenant = TenantContextHolder.getTenantId();
        if (tenant == null || tenant <= 0 || TenantContextHolder.isIgnore()
                || (!actor.isPlatformAdmin() && !tenant.equals(actor.getTenantId()))) {
            throw new BusinessException(403, "请选择有效的操作租户");
        }
        return tenant;
    }

    /** 新增默认普通账号，编辑时缺省沿用原值。仅平台能切换普通和平台类型，不再新授历史类型 1。 */
    public int accountType(Integer existing, Integer requested) {
        int current = existing == null ? 0 : existing;
        if (requested == null || requested == current) return current;
        requirePlatform();
        if (requested != 0 && !UserContext.isPlatformAccount(requested)) {
            throw new BusinessException(400, "不支持的账户类型");
        }
        return requested;
    }

    /** 防止通过编辑、重置密码、删除或覆盖角色间接控制更高权限的账号。批量操作先整批校验。 */
    public void checkUsers(Collection<SysUser> users) {
        long tenant = tenant();
        boolean platform = SecurityHelper.isPlatformAdmin();
        for (var user : users) {
            if (Boolean.TRUE.equals(tenants.getEnable()) && !Objects.equals(tenant, user.getTenantId())) {
                throw new BusinessException(403, "无权修改其他租户的用户");
            }
            if (!platform && user.getAccountType() != null && user.getAccountType() != 0) {
                throw new BusinessException(403, "仅平台管理员可管理此类账号");
            }
        }
        if (users.isEmpty() || SecurityHelper.isAdmin()) return;
        Long roleId = roles.selectIdByCode(UserContext.TENANT_ADMIN_ROLE);
        if (roleId != null && assignments.exists(new LambdaQueryWrapper<SysUserRole>()
                .eq(SysUserRole::getRoleId, roleId)
                .in(SysUserRole::getUserId, users.stream().map(SysUser::getId).toList()))) {
            throw new BusinessException(403, "无权管理租户管理员账号");
        }
    }

    /** 两个方向的成员分配均按数据库角色编码授权，不能通过角色 ID 或停用后的重新绑定绕过。 */
    public void checkGrants(Collection<Long> roleIds) {
        tenant();
        if (roleIds == null || roleIds.isEmpty()) return;
        var ids = roleIds.stream().distinct().toList();
        if (ids.stream().anyMatch(Objects::isNull)) throw new BusinessException(400, "无效的角色");
        List<SysRole> selected = roles.selectByIds(ids);
        if (selected.size() != ids.size()) throw new BusinessException(400, "角色不存在");
        for (var role : selected) {
            String code = role.getRoleCode();
            if ("SUPER_ADMIN".equalsIgnoreCase(code)) requirePlatform();
            if (UserContext.TENANT_ADMIN_ROLE.equalsIgnoreCase(code) && !SecurityHelper.isAdmin()) {
                throw new BusinessException(403, "无权分配租户管理员角色");
            }
        }
    }

    /** 角色定义跨租户共享，内置管理角色的状态、菜单和数据权限仅允许平台管理员维护。 */
    public static void checkDefinition(String code) {
        if ("SUPER_ADMIN".equalsIgnoreCase(code) || UserContext.TENANT_ADMIN_ROLE.equalsIgnoreCase(code)) {
            requirePlatform();
        }
    }
}
