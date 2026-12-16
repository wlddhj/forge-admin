package com.forge.modules.workflow.framework;

import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;

/**
 * 工作流权限支撑（上帝类拆分第四批抽取）：
 * hasWorkflowAdminRole 原三份逐字副本（WfProcessInstanceServiceImpl/WfTaskServiceImpl/WfUrgeService）收敛于此。
 *
 * @author forge-admin
 */
public final class WorkflowPermissionSupport {

    private WorkflowPermissionSupport() {
    }

    /** 在非 HTTP 的调用入口复用工作流菜单权限，调用方先建立用户认证上下文。 */
    public static boolean hasAuthority(String code) {
        var authentication = SecurityHelper.getAuthentication();
        return SecurityHelper.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(authority -> code.equals(authority.getAuthority()));
    }

    /** 只读排查和进度摘要允许两类管理员。入口仍需校验对应权限码及操作租户。 */
    public static boolean canDiagnose() {
        return SecurityHelper.isAdmin() || hasWorkflowAdminRole();
    }

    /**
     * 工作流办理、参与人和发起范围豁免沿用专门角色与历史类型 1。
     * 平台或租户管理身份本身不代表候选人，也不授予撤回、代办或查看评论附件的资格。
     */
    public static boolean hasWorkflowAdminRole() {
        UserContext user = UserContext.get();
        return user != null && (user.isLegacyAdmin() || user.hasRole("admin") || user.hasRole("workflow_admin"));
    }
}
