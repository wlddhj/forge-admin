package com.forge.modules.workflow.framework;

import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 验证部门负责人候选人使用账号 ID 并遵守流程租户边界。 */
class WorkflowDeptLeaderTest {

    private final SysUserMapper users = mock(SysUserMapper.class);

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void resolvesByStableUserIdAfterUsernameChanges() {
        TenantContextHolder.setTenantId(1L);
        SysDept dept = dept(1L, 7L);
        SysUser leader = user(1L, 1);
        leader.setUsername("renamed");
        when(users.selectById(7L)).thenReturn(leader);

        assertEquals(7L, WorkflowSupport.resolveDeptLeaderUserId(dept, users, "test"));
        verify(users).selectById(7L);
        verifyNoMoreInteractions(users);
    }

    @Test
    void usesLegacyAccountOnlyWhenThereIsNoBinding() {
        TenantContextHolder.setTenantId(1L);
        when(users.selectByUsernameSimple(1L, "legacy")).thenReturn(user(1L, 1));

        assertEquals(7L, WorkflowSupport.resolveDeptLeaderUserId(dept(1L, null), users, "test"));
        assertNull(WorkflowSupport.resolveDeptLeaderUserId(dept(1L, 42L), users, "test"));
    }

    @Test
    void rejectsCrossTenantAndDisabledLeaders() {
        TenantContextHolder.setTenantId(1L);
        assertNull(WorkflowSupport.resolveDeptLeaderUserId(dept(2L, 7L), users, "test"));
        verifyNoInteractions(users);

        when(users.selectById(7L)).thenReturn(user(2L, 1), user(1L, 0));
        assertNull(WorkflowSupport.resolveDeptLeaderUserId(dept(1L, 7L), users, "test"));
        assertNull(WorkflowSupport.resolveDeptLeaderUserId(dept(1L, 7L), users, "test"));
    }

    private static SysDept dept(Long tenantId, Long leaderId) {
        SysDept dept = new SysDept();
        dept.setTenantId(tenantId);
        dept.setLeaderUserId(leaderId);
        dept.setLeader("legacy");
        return dept;
    }

    private static SysUser user(Long tenantId, int status) {
        SysUser user = new SysUser();
        user.setId(7L);
        user.setTenantId(tenantId);
        user.setStatus(status);
        return user;
    }
}
