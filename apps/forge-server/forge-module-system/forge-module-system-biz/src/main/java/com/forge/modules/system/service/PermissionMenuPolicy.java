package com.forge.modules.system.service;

import com.forge.common.utils.UserContext;
import com.forge.framework.plugin.menu.PluginMenuFilter;
import com.forge.modules.system.entity.SysUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 登录和权限诊断都按目标账号归属租户计算套餐、插件边界，不借用操作者身份。 */
@Component
@RequiredArgsConstructor
public class PermissionMenuPolicy {
    private final SysMenuService menus;
    private final Optional<PluginMenuFilter> plugins;

    /** allowed 为 null 仅代表平台账号不受套餐限制，空集则表示没有可用授权。 */
    public record Boundary(Set<Long> allowed, Set<Long> excluded) {
        /** 空套餐必须提前拒绝，不能把空集合传给会省略 IN 条件的 Mapper。 */
        public boolean empty() {
            return allowed != null && allowed.isEmpty();
        }
    }

    /** 平台账号同样受插件开关限制，未安装插件模块时不排除菜单。 */
    public Boundary resolve(SysUser user) {
        Set<Long> allowed = UserContext.isPlatformAccount(user.getAccountType())
                ? null : menus.getPackageAllowedMenuIds(user.getTenantId());
        if (allowed != null && allowed.isEmpty()) return new Boundary(Set.of(), Set.of());
        var excluded = plugins.map(filter -> filter.getExcludedPluginMenuIds(user.getTenantId())).orElse(List.of());
        return new Boundary(allowed, Set.copyOf(excluded));
    }
}
