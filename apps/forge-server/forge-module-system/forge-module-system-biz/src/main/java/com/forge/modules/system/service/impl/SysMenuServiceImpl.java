package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.bean.copier.CopyOptions;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.common.utils.UserContext;
import com.forge.framework.plugin.menu.PluginMenuFilter;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.dto.menu.MenuRequest;
import com.forge.modules.system.dto.menu.MenuResponse;
import com.forge.modules.system.dto.menu.MenuTreeResponse;
import com.forge.modules.system.entity.SysMenu;
import com.forge.modules.system.mapper.SysMenuMapper;
import com.forge.modules.system.service.SysMenuService;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 菜单服务实现
 *
 * @author standadmin
 */
@Service
@RequiredArgsConstructor
public class SysMenuServiceImpl extends ServiceImpl<SysMenuMapper, SysMenu> implements SysMenuService {

    /** 站内路径可相对父目录填写，禁止把双斜杠开头的跨站地址当作站内路径。 */
    private static final Pattern INTERNAL_MENU_PATH = Pattern.compile("(?!//)[\\w/-]+");

    private final SysMenuMapper sysMenuMapper;
    private final CacheManager cacheManager;
    private final TenantApi tenantApi;
    private final UserAuthCacheService userAuthCacheService;
    /** 插件菜单过滤（无插件模块装配时为 empty，菜单不过滤，行为与底座无插件一致） */
    private final Optional<PluginMenuFilter> pluginMenuFilter;

    @Override
    public void refreshMenuCache() {
        Cache cache = cacheManager.getCache("menu");
        if (cache != null) {
            cache.clear();
        }
        // 菜单变更影响权限码，同步失效认证缓存
        userAuthCacheService.evictAll();
    }

    @Override
    public List<MenuResponse> listMenus(String menuName, Integer status) {
        LambdaQueryWrapper<SysMenu> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(menuName), SysMenu::getMenuName, menuName)
                .eq(status != null, SysMenu::getStatus, status)
                .orderByAsc(SysMenu::getSortOrder);

        List<SysMenu> menus = list(wrapper);
        return menus.stream().map(this::convertToResponse).collect(Collectors.toList());
    }

    @Override
    public List<MenuTreeResponse> getMenuTree() {
        List<SysMenu> menus = lambdaQuery()
                .eq(SysMenu::getStatus, 1)
                .orderByAsc(SysMenu::getSortOrder)
                .list();
        UserContext userContext = UserContext.get();
        if (userContext == null || !userContext.isPlatformAdmin()) {
            Set<Long> allowedMenuIds = getPackageAllowedMenuIds(
                    userContext == null ? null : userContext.getTenantId());
            if (allowedMenuIds.isEmpty()) {
                return new ArrayList<>();
            }
            menus = menus.stream().filter(menu -> allowedMenuIds.contains(menu.getId())).collect(Collectors.toList());
        }
        menus = filterPluginMenus(menus, userContext == null ? null : userContext.getTenantId());
        return buildMenuTree(menus, 0L, false);
    }

    @Override
    @Cacheable(value = "menu", key = "'" + UserAuthCacheService.MENU_KEY_PREFIX + "' + #userId", unless = "#result == null || #result.isEmpty()")
    public List<MenuTreeResponse> getUserMenuTree(Long userId) {
        List<SysMenu> menus = sysMenuMapper.selectMenusByUserId(userId);
        UserContext userContext = UserContext.get();
        if (userContext == null || !userContext.isPlatformAdmin()) {
            Set<Long> allowedMenuIds = getPackageAllowedMenuIds(
                    userContext == null ? null : userContext.getTenantId());
            if (allowedMenuIds.isEmpty()) {
                return new ArrayList<>();
            }
            menus = menus.stream().filter(menu -> allowedMenuIds.contains(menu.getId())).collect(Collectors.toList());
        }
        menus = filterPluginMenus(menus, userContext == null ? null : userContext.getTenantId());
        return buildMenuTree(menus, 0L, true);
    }

    /**
     * 插件启停过滤：plugin_code 非空且该插件未在此租户启用的菜单剔除（含平台超管，02 设计假设）。
     * 插件体系未装配（无 PluginMenuFilter Bean）时原样返回。
     */
    private List<SysMenu> filterPluginMenus(List<SysMenu> menus, Long tenantId) {
        return pluginMenuFilter.map(filter -> {
            if (menus.stream().noneMatch(menu -> menu.getPluginCode() != null)) {
                return menus;
            }
            Set<String> enabledCodes = filter.getEnabledPluginCodes(tenantId);
            return menus.stream()
                    .filter(menu -> menu.getPluginCode() == null || enabledCodes.contains(menu.getPluginCode()))
                    .collect(Collectors.toList());
        }).orElse(menus);
    }

    @Override
    public Set<Long> getPackageAllowedMenuIds(Long tenantId) {
        List<Long> packageMenuIds = tenantApi.getTenantPackageMenuIds(tenantId);
        if (packageMenuIds == null || packageMenuIds.isEmpty()) {
            return new HashSet<>();
        }

        // 套餐中允许的子菜单需要祖先目录才能构成有效树；祖先是否最终可见由调用方与其他菜单集合的交集决定。
        Set<Long> allowedMenuIds = new HashSet<>(packageMenuIds);
        Map<Long, SysMenu> allMenusById = sysMenuMapper.selectList(null).stream()
                .collect(Collectors.toMap(SysMenu::getId, menu -> menu, (first, ignored) -> first));
        for (Long menuId : packageMenuIds) {
            SysMenu menu = allMenusById.get(menuId);
            Set<Long> visited = new HashSet<>();
            while (menu != null && menu.getParentId() != null && menu.getParentId() != 0L) {
                Long parentId = menu.getParentId();
                if (!visited.add(parentId)) {
                    break;
                }
                allowedMenuIds.add(parentId);
                menu = allMenusById.get(parentId);
            }
        }
        return allowedMenuIds;
    }

    @Override
    public MenuResponse getMenuDetail(Long id) {
        SysMenu menu = getById(id);
        if (menu == null) {
            throw new BusinessException("菜单不存在");
        }
        return convertToResponse(menu);
    }

    @Override
    @CacheEvict(value = "menu", allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void addMenu(MenuRequest request) {
        SysMenu menu = new SysMenu();
        applyMenuRequest(request, menu);
        save(menu);
        userAuthCacheService.evictAll();
    }

    @Override
    @CacheEvict(value = "menu", allEntries = true)
    @Transactional(rollbackFor = Exception.class)
    public void updateMenu(MenuRequest request) {
        SysMenu menu = getById(request.getId());
        if (menu == null) {
            throw new BusinessException("菜单不存在");
        }
        applyMenuRequest(request, menu);
        updateById(menu);
        // 插件归属两列允许清空（改为底座菜单）：copy 与 updateById 均忽略 null，须显式 set
        update(Wrappers.<SysMenu>lambdaUpdate()
                .eq(SysMenu::getId, request.getId())
                .set(SysMenu::getPluginCode, request.getPluginCode())
                .set(SysMenu::getPluginMenuKey, request.getPluginMenuKey()));
        userAuthCacheService.evictAll();
    }

    /** 兼容未传开关的旧客户端。外链标识始终按地址重算，只有站内页面保留新窗口配置。 */
    private void applyMenuRequest(MenuRequest request, SysMenu menu) {
        BeanUtil.copyProperties(request, menu, CopyOptions.create().setIgnoreNullValue(true));
        String routePath = StrUtil.trim(menu.getRoutePath());
        menu.setRoutePath(routePath);
        boolean external = !Integer.valueOf(2).equals(menu.getMenuType())
                && (StrUtil.startWithIgnoreCase(routePath, "http://") || StrUtil.startWithIgnoreCase(routePath, "https://"));
        menu.setIsExternal(external ? 1 : 0);
        boolean newWindow = !external && Integer.valueOf(1).equals(menu.getMenuType())
                && Integer.valueOf(1).equals(menu.getIsNewWindow());
        if (newWindow && (routePath == null || !INTERNAL_MENU_PATH.matcher(routePath).matches())) {
            throw new BusinessException("新窗口打开需要有效的站内路由路径");
        }
        menu.setIsNewWindow(newWindow ? 1 : 0);
    }

    @Override
    @CacheEvict(value = "menu", allEntries = true)
    public void deleteMenu(Long id) {
        // 检查是否存在子菜单
        if (sysMenuMapper.hasChildren(id) > 0) {
            throw new BusinessException(ResultCode.MENU_HAS_CHILDREN);
        }
        removeById(id);
        userAuthCacheService.evictAll();
    }

    private List<MenuTreeResponse> buildMenuTree(List<SysMenu> menus, Long parentId, boolean excludeButtons) {
        List<MenuTreeResponse> tree = new ArrayList<>();

        Map<Long, List<SysMenu>> menuMap = menus.stream()
                .filter(m -> !excludeButtons || m.getMenuType() != 2)
                .collect(Collectors.groupingBy(SysMenu::getParentId));

        List<SysMenu> parentMenus = menuMap.getOrDefault(parentId, new ArrayList<>());
        for (SysMenu menu : parentMenus) {
            MenuTreeResponse node = convertToTreeResponse(menu);
            node.setChildren(buildMenuTree(menus, menu.getId(), excludeButtons));
            tree.add(node);
        }

        return tree;
    }

    private MenuResponse convertToResponse(SysMenu menu) {
        MenuResponse response = new MenuResponse();
        BeanUtil.copyProperties(menu, response);
        return response;
    }

    private MenuTreeResponse convertToTreeResponse(SysMenu menu) {
        MenuTreeResponse response = new MenuTreeResponse();
        BeanUtil.copyProperties(menu, response);
        return response;
    }
}
