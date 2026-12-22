package com.forge.modules.system.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.dto.menu.MenuRequest;
import com.forge.modules.system.entity.SysMenu;
import com.forge.modules.system.mapper.SysMenuMapper;
import com.forge.modules.system.service.UserAuthCacheService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.cache.CacheManager;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 验证站内新窗口配置的保存、编辑回显和用户菜单树下发。 */
class SysMenuServiceImplTest {

    private final SysMenuMapper mapper = mock(SysMenuMapper.class);
    private final UserAuthCacheService authCache = mock(UserAuthCacheService.class);
    private final SysMenuServiceImpl service = spy(new SysMenuServiceImpl(
            mapper, mock(CacheManager.class), mock(TenantApi.class), authCache, Optional.empty()));

    @ParameterizedTest
    @CsvSource({
            "1, /system/user, 1, 0, 1",
            "1, user,         , 0, 0",
            "1, HTTPS://example.org, 1, 1, 0",
            "0, /system,      1, 0, 0",
            "2, ,             1, 0, 0"
    })
    void addMenuSeparatesExternalLinksFromWindowPreference(int type, String path, Integer flag,
                                                           int external, int newWindow) {
        MenuRequest request = new MenuRequest();
        request.setMenuType(type);
        request.setRoutePath(path);
        request.setIsExternal(1 - external);
        request.setIsNewWindow(flag);
        doReturn(true).when(service).save(any(SysMenu.class));
        service.addMenu(request);

        ArgumentCaptor<SysMenu> saved = ArgumentCaptor.forClass(SysMenu.class);
        verify(service).save(saved.capture());
        assertEquals(external, saved.getValue().getIsExternal());
        assertEquals(newWindow, saved.getValue().getIsNewWindow());
        verify(authCache).evictAll();
    }

    @Test
    void editPreservesOmittedFlagAndSupportsExplicitDisable() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysMenu.class);
        SysMenu menu = new SysMenu();
        menu.setId(10L);
        menu.setParentId(0L);
        menu.setMenuType(1);
        menu.setRoutePath("/system/user");
        menu.setIsNewWindow(1);
        doReturn(menu).when(service).getById(10L);
        doReturn(true).when(service).updateById(any(SysMenu.class));
        doReturn(true).when(service).update(any());
        when(mapper.selectMenusByUserId(7L)).thenReturn(List.of(menu));
        doReturn(Set.of(10L)).when(service).getPackageAllowedMenuIds(null);

        MenuRequest request = new MenuRequest();
        request.setId(10L);
        request.setMenuName("用户");
        service.updateMenu(request);
        assertEquals(1, service.getMenuDetail(10L).getIsNewWindow());
        assertEquals(1, service.getUserMenuTree(7L).getFirst().getIsNewWindow());

        request.setIsNewWindow(0);
        service.updateMenu(request);
        assertEquals(0, service.getUserMenuTree(7L).getFirst().getIsNewWindow());
    }

    @Test
    void newWindowRejectsProtocolRelativeAddress() {
        MenuRequest request = new MenuRequest();
        request.setMenuType(1);
        request.setRoutePath("//example.org");
        request.setIsNewWindow(1);
        assertThrows(BusinessException.class, () -> service.addMenu(request));
        verify(service, never()).save(any(SysMenu.class));
    }
}
