package com.forge.modules.system.service;

import com.forge.common.enumeration.DataScope;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证认证上下文和 SecurityHelper 对管理身份及数据范围的判断。 */
class AdminIdentityTest {
    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    void absentIdentityAndRoleNamesAloneNeverGrantPlatformAccess() {
        assertFalse(SecurityHelper.isAdmin());
        assertFalse(SecurityHelper.isTenantAdmin());
        assertFalse(SecurityHelper.isPlatformAdmin());
        assertFalse(SecurityHelper.hasAllDataScope());

        var actor = new UserContext();
        actor.setUsername("admin");
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("SUPER_ADMIN");
        actor.setRoles(Arrays.asList(null, new UserContext.DataScopeRoleInfo(), role));
        UserContext.set(actor);
        for (var type : Arrays.asList(null, 0, 3)) {
            actor.setAccountType(type);
            assertFalse(SecurityHelper.isAdmin());
            assertFalse(SecurityHelper.isPlatformAdmin());
        }
    }

    @Test
    void platformAndTenantAreDistinctAndRoleRevocationTakesEffect() {
        var actor = new UserContext();
        UserContext.set(actor);
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("tenant_admin");
        actor.setRoles(List.of(role));
        assertFalse(SecurityHelper.isAdmin());
        actor.setAccountType(0);
        assertTrue(SecurityHelper.isTenantAdmin());
        assertTrue(SecurityHelper.isAdmin());
        assertFalse(SecurityHelper.isPlatformAdmin());
        actor.setAccountType(2);
        assertTrue(SecurityHelper.isPlatformAdmin());
        assertFalse(SecurityHelper.isTenantAdmin());
        assertTrue(SecurityHelper.isAdmin());
        actor.setRoles(List.of());
        actor.setAccountType(1);
        assertTrue(SecurityHelper.isTenantAdmin());
        assertFalse(SecurityHelper.isPlatformAdmin());
        actor.setAccountType(0);
        assertFalse(SecurityHelper.isAdmin());
    }

    @Test
    void dataScopeDoesNotImplyOrFollowAdminIdentity() {
        var actor = new UserContext();
        UserContext.set(actor);
        actor.setMaxDataScope(DataScope.ALL);
        actor.setAccountType(0);
        assertTrue(SecurityHelper.hasAllDataScope());
        assertFalse(SecurityHelper.isAdmin());
        actor.setMaxDataScope(DataScope.SELF);
        for (int type : List.of(1, 2)) {
            actor.setAccountType(type);
            assertTrue(SecurityHelper.isAdmin());
            assertFalse(SecurityHelper.hasAllDataScope());
        }
    }
}
