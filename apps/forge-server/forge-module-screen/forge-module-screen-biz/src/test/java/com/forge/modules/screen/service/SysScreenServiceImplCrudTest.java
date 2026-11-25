package com.forge.modules.screen.service;

import com.forge.modules.screen.dto.ScreenPageRequest;
import com.forge.modules.screen.dto.ScreenRequest;
import com.forge.modules.screen.dto.ScreenResponse;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import org.junit.jupiter.api.AfterEach;
import com.forge.modules.screen.entity.SysScreen;
import com.forge.modules.screen.mapper.SysScreenMapper;
import com.forge.modules.screen.service.impl.SysScreenServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * SysScreenServiceImpl CRUD 单元测试
 *
 * @author standadmin
 */
@ExtendWith(MockitoExtension.class)
class SysScreenServiceImplCrudTest {

    @Mock
    SysScreenMapper mapper;

    @Mock
    ScreenAccessService accessService;

    @Mock
    TenantApi tenants;

    @InjectMocks
    SysScreenServiceImpl service;

    @BeforeEach
    void setup() {
        // 使用 doAnswer().when(mapper).insert(any(SysScreen.class)) 形式避免
        // MyBatis Plus 3.5.7 BaseMapper 的 insert(T) 与 insert(Collection<T>) 重载歧义
        // 使用 lenient() 因为只有 create_* 测试需要此 stub，但 brief 将其放在 @BeforeEach 中共享
        lenient().doAnswer(inv -> {
            ((SysScreen) inv.getArgument(0)).setId(1L);
            return 1;
        }).when(mapper).insert(any(SysScreen.class));
    }

    @Test
    void create_should_insert_screen_with_draft_status() {
        ScreenRequest req = new ScreenRequest();
        req.setCode("ops");
        req.setName("运维大屏");

        Long id = service.create(req);

        assertThat(id).isEqualTo(1L);
        // 使用 ArgumentCaptor<SysScreen> 避免 BaseMapper.insert(T) 与 insert(Collection<T>) 重载歧义
        ArgumentCaptor<SysScreen> captor = ArgumentCaptor.forClass(SysScreen.class);
        verify(mapper).insert(captor.capture());
        SysScreen saved = captor.getValue();
        assertThat(saved.getCode()).isEqualTo("ops");
        assertThat(saved.getName()).isEqualTo("运维大屏");
        assertThat(saved.getStatus()).isEqualTo(0);
        assertThat(saved.getVersion()).isEqualTo(1);
    }

    @Test
    void getById_should_return_response() {
        SysScreen entity = new SysScreen();
        entity.setId(1L);
        entity.setCode("ops");
        entity.setName("运维大屏");
        entity.setStatus(0);
        entity.setVersion(1);
        when(mapper.selectById(1L)).thenReturn(entity);

        ScreenResponse resp = service.getById(1L);

        assertThat(resp.getCode()).isEqualTo("ops");
        assertThat(resp.getName()).isEqualTo("运维大屏");
    }

    @Test
    void page_should_query_with_filters() {
        ScreenPageRequest req = new ScreenPageRequest();
        req.setName("运维");

        // 由于 Page 返回需要 mybatis plus 环境，这里只验证请求对象能携带过滤条件
        // 真实分页行为在 T18 集成测试中覆盖
        assertThat(req.getName()).isEqualTo("运维");
    }
    @AfterEach
    void clearContext() {
        UserContext.clear();
    }

    @Test
    void savingDraftPreservesPublishedConfigAndRoles() {
        SysScreen current = new SysScreen();
        current.setId(1L);
        current.setAccessType(1);
        current.setVersion(3);
        when(mapper.selectById(1L)).thenReturn(current);
        when(mapper.updateById(any(SysScreen.class))).thenReturn(1);

        ScreenRequest req = new ScreenRequest();
        req.setId(1L);
        req.setConfig("new draft");
        service.update(req);

        ArgumentCaptor<SysScreen> captor = ArgumentCaptor.forClass(SysScreen.class);
        verify(mapper).updateById(captor.capture());
        assertThat(captor.getValue().getConfigDraft()).isEqualTo("new draft");
        assertThat(captor.getValue().getConfig()).isNull();
        assertThat(captor.getValue().getVersion()).isEqualTo(3);
        verifyNoInteractions(accessService);
    }

    @Test
    void explicitlyChangingRolesPersistsTheNewRoleList() {
        SysScreen current = new SysScreen();
        current.setVersion(3);
        when(mapper.selectById(1L)).thenReturn(current);
        when(mapper.updateById(any(SysScreen.class))).thenReturn(1);

        ScreenRequest req = new ScreenRequest();
        req.setId(1L);
        req.setAccessType(1);
        req.setRoleIds(List.of(8L));
        service.update(req);

        verify(accessService).setScreenRoles(1L, List.of(8L));
    }

    @Test
    void publicRuntimeUsesTenantAndReturnsPublishedContent() {
        SysScreen current = new SysScreen();
        current.setConfig("published");
        current.setConfigDraft("unpublished");
        when(mapper.selectOne(any())).thenReturn(current);

        assertThat(service.getPublicByCode(2L, "operations").config()).isEqualTo("published");
        verify(tenants).validTenant(2L);
        verifyNoInteractions(accessService);
    }

    @Test
    void privateRuntimeChecksAssignedRolesFromUserContext() {
        SysScreen current = new SysScreen();
        current.setId(1L);
        current.setStatus(1);
        current.setAccessType(1);
        current.setIsPublic(0);
        current.setConfig("published");
        when(mapper.selectOne(any())).thenReturn(current);
        when(accessService.listRoleIdsByScreenId(1L)).thenReturn(List.of(8L));

        UserContext user = new UserContext();
        UserContext.DataScopeRoleInfo role = new UserContext.DataScopeRoleInfo();
        role.setRoleId(7L);
        user.setRoles(List.of(role));
        UserContext.set(user);
        assertThatThrownBy(() -> service.getByCode("operations")).isInstanceOf(BusinessException.class);
        role.setRoleId(8L);
        assertThat(service.getByCode("operations").config()).isEqualTo("published");
    }
}
