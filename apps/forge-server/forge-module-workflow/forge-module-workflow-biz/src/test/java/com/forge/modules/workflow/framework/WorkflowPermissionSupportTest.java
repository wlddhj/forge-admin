package com.forge.modules.workflow.framework;

import com.forge.common.utils.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工作流的管理员排查资格与候选人豁免必须独立。 */
class WorkflowPermissionSupportTest {
    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    void readOnlyAdministrationDoesNotGrantWorkflowOverride() {
        assertFalse(WorkflowPermissionSupport.canDiagnose());
        var actor = new UserContext();
        UserContext.set(actor);
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        actor.setRoles(List.of(role));
        for (int type : List.of(0, 2)) {
            actor.setAccountType(type);
            assertTrue(WorkflowPermissionSupport.canDiagnose());
            assertFalse(WorkflowPermissionSupport.hasWorkflowAdminRole());
        }
        actor.setAccountType(0);
        role.setRoleCode("SUPER_ADMIN");
        assertFalse(WorkflowPermissionSupport.canDiagnose());
        role.setRoleCode("WORKFLOW_ADMIN");
        assertTrue(WorkflowPermissionSupport.canDiagnose());
        assertTrue(WorkflowPermissionSupport.hasWorkflowAdminRole());
        actor.setRoles(List.of());
        actor.setAccountType(1);
        assertTrue(WorkflowPermissionSupport.hasWorkflowAdminRole());
    }
}
