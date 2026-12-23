package com.forge.modules.demo.bizview;

import com.forge.framework.plugin.guard.PluginStateResolver;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** 项目审批从工作流控制器进入时仍受示例插件、业务权限及当前实例绑定约束。 */
class ProjectBizViewProviderTest {
    @Test
    void requiresEnabledPluginPermissionAndCurrentBinding() {
        BizProjectMapper projects = mock(BizProjectMapper.class);
        BizProject project = new BizProject();
        project.setProcessInstanceId(101L);
        when(projects.selectById(42L)).thenReturn(project);
        PluginStateResolver plugins = mock(PluginStateResolver.class);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("plugins", plugins);
        var provider = new ProjectBizViewProvider(projects, beans.getBeanProvider(PluginStateResolver.class));
        TenantContextHolder.setTenantId(7L);
        try (var permissions = mockStatic(WorkflowPermissionSupport.class)) {
            permissions.when(() -> WorkflowPermissionSupport.hasAuthority("demo:project:query")).thenReturn(true);
            assertFalse(provider.canOpenApprovalEntry("42", 101L));
            when(plugins.isEnabled(7L, "demo")).thenReturn(true);
            assertTrue(provider.canOpenApprovalEntry("42", 101L));
            assertFalse(provider.canOpenApprovalEntry("42", 102L));
            assertFalse(provider.canOpenApprovalEntry("bad", 101L));
            permissions.when(() -> WorkflowPermissionSupport.hasAuthority("demo:project:query")).thenReturn(false);
            assertFalse(provider.canOpenApprovalEntry("42", 101L));
        } finally {
            TenantContextHolder.clear();
        }
    }
}
