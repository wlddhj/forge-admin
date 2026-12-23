package com.forge.modules.workflow.framework.ai;

import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentDefinition.RunGuard;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;

/** 在图节点线程中按请求身份复核模型可见范围，用后恢复原线程的上下文。 */
public final class WorkflowAgentGuard {
    private WorkflowAgentGuard() {}

    /** 每次外发（含重试）都执行同一业务校验，复核失败时不再请求模型。 */
    public static RunGuard beforeModel(Runnable recheck) {
        var tenant = TenantContextHolder.getTenantId();
        var applicant = UserContext.get();
        var check = new DelegatingSecurityContextRunnable(() -> {
            var previousTenant = TenantContextHolder.getTenantId();
            boolean ignored = TenantContextHolder.isIgnore();
            var previousUser = UserContext.get();
            try {
                TenantContextHolder.setIgnore(false);
                TenantContextHolder.setTenantId(tenant);
                UserContext.set(applicant);
                recheck.run();
            } finally {
                TenantContextHolder.clear();
                if (previousTenant != null) TenantContextHolder.setTenantId(previousTenant);
                if (ignored) TenantContextHolder.setIgnore(true);
                if (previousUser == null) UserContext.clear();
                else UserContext.set(previousUser);
            }
        });
        return new RunGuard(id -> {}, check);
    }
}
