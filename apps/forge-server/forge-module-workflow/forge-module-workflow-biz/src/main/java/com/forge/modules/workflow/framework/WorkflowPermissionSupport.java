package com.forge.modules.workflow.framework;

import com.aizuda.bpm.engine.entity.FlwProcess;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.workflow.entity.WfProcessExt;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.Supplier;

/**
 * 工作流权限支撑（上帝类拆分第四批抽取）：
 * hasWorkflowAdminRole 原三份逐字副本（WfProcessInstanceServiceImpl/WfTaskServiceImpl/WfUrgeService）收敛于此。
 *
 * @author forge-admin
 */
@Slf4j
public final class WorkflowPermissionSupport {

    private WorkflowPermissionSupport() {
    }

    /** 在非 HTTP 的调用入口复用工作流菜单权限，调用方先建立用户认证上下文。 */
    public static boolean hasAuthority(String code) {
        var authentication = SecurityHelper.getAuthentication();
        return SecurityHelper.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(authority -> code.equals(authority.getAuthority()));
    }

    /** 正式发起与辅助填表共用发起范围。仅指定人员模式需要读取名单，格式异常时拒绝。 */
    public static void requireStartScope(FlwProcess process, Long userId, Supplier<WfProcessExt> extension,
                                         ObjectMapper mapper) {
        if (userId == null) throw new BusinessException(401, "未获取到当前用户信息");
        if (allowsStart(process.getId(), process.getUseScope(), userId, () -> {
            WfProcessExt ext = extension.get();
            return ext == null ? null : ext.getUseScopeUsers();
        }, mapper)) return;
        if (Integer.valueOf(2).equals(process.getUseScope())) {
            throw new BusinessException(403, "该流程已设置为不可发起，请联系管理员");
        }
        throw new BusinessException(403, "您没有该流程的发起权限");
    }

    /** 按已部署的范围判断本人能否发起，批量查找时可复用预取的人员名单，无需逐个查库或抛异常。 */
    public static boolean allowsStart(Long processId, Integer scope, Long userId, Supplier<String> members,
                                      ObjectMapper mapper) {
        if (userId == null) return false;
        if (scope == null || scope <= 0 || hasWorkflowAdminRole()) return true;
        if (scope != 1) return false;
        String json = members.get();
        if (json == null) return false;
        try {
            // 小整数也须解析成 Long 才能与登录用户编号准确比较。
            List<Long> users = mapper.readValue(json, new TypeReference<List<Long>>() {});
            return users != null && users.contains(userId);
        } catch (RuntimeException invalid) {
            log.warn("流程发起范围格式无效，拒绝访问 processId={}", processId);
            return false;
        }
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
