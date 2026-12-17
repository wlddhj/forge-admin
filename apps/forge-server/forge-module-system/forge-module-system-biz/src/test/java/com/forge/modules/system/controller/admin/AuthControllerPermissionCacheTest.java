package com.forge.modules.system.controller.admin;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.SysMenuService;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 验证用户信息加载时仅失效权限不一致的认证缓存，平台超管切换租户时仍使用账号所属租户。 */
@ExtendWith(MockitoExtension.class)
class AuthControllerPermissionCacheTest {

    @Mock
    private SysMenuService menus;
    @Mock
    private SysUserService users;
    @Mock
    private UserAuthCacheService cache;
    @InjectMocks
    private AuthController controller;

    @BeforeEach
    void setUp() {
        UserContext userContext = new UserContext();
        userContext.setTenantId(1L);
        userContext.setUsername("admin");
        userContext.setUserId(10L);
        UserContext.set(userContext);
        TenantContextHolder.setTenantId(2L);

        SysUser user = new SysUser();
        user.setId(10L);
        user.setUsername("admin");
        user.setTenantId(1L);
        user.setStatus(1);
        when(users.getByUsername(1L, "admin")).thenReturn(user);
        when(users.getUserPermissionCodes(user)).thenReturn(List.of("system:dept:list", "system:dept:import"));
    }

    @AfterEach
    void clearContext() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void evictsStaleCachedPermissionsForTheAuthenticatedAccount() {
        setCachedAuthorities("system:dept:list");

        assertEquals(List.of("system:dept:list", "system:dept:import"), controller.getUserInfo().getData().getPermissions());
        verify(cache).evictUser(1L, "admin");
        assertEquals(2L, TenantContextHolder.getTenantId());
    }

    @Test
    void keepsCacheWhenSamePermissionsAreInADifferentOrder() {
        setCachedAuthorities("system:dept:import", "system:dept:list");

        controller.getUserInfo();

        verifyNoInteractions(cache);
    }

    @Test
    void roleChangeWithSamePermissionsAlsoInvalidatesIdentityAndMenus() {
        setCachedAuthorities("system:dept:list", "system:dept:import");
        when(users.getUserRoleCodes(10L)).thenReturn(List.of("TENANT_ADMIN"));

        controller.getUserInfo();

        verify(cache).evictUser(1L, "admin");
        verify(cache).evictUserMenu(10L);
    }

    @Test
    void menusAndIdentityUseHomeTenantAndRestoreContextEvenAfterFailure() {
        UserContext.get().setAccountType(2);
        TenantContextHolder.setIgnore(true);
        when(menus.getUserMenuTree(10L)).thenAnswer(call -> {
            assertEquals(1L, TenantContextHolder.getTenantId());
            assertFalse(TenantContextHolder.isIgnore());
            throw new IllegalStateException("模拟读取菜单失败");
        });
        when(users.getUserRoleCodes(10L)).thenAnswer(call -> {
            assertEquals(1L, TenantContextHolder.getTenantId());
            assertFalse(TenantContextHolder.isIgnore());
            return List.of();
        });
        controller.getUserInfo();
        assertThrows(IllegalStateException.class, controller::getUserMenus);
        assertEquals(2L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    private static void setCachedAuthorities(String... codes) {
        var authorities = List.of(codes).stream().map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("admin", null, authorities));
    }
}
