package com.forge.modules.demo.bizview;

import com.forge.framework.plugin.guard.PluginStateResolver;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.demo.dto.ProjectResponse;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.system.util.DictLabelUtils;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** 项目审批从工作流控制器进入时仍受示例插件、业务权限及当前实例绑定约束。 */
class ProjectBizViewProviderTest {
    @Test
    void declaresOnlyBusinessFieldsAndPreservesFieldTypes() {
        BizProjectMapper projects = mock(BizProjectMapper.class);
        BizProject project = new BizProject();
        project.setProcessInstanceId(101L);
        project.setProcessNo("WF202611220001");
        project.setTotalAmount(new BigDecimal("6666.00"));
        project.setProjectDate(LocalDate.of(2028, 2, 29));
        project.setBidOpeningTime(LocalDateTime.of(2028, 3, 15, 9, 30, 45));
        project.setBidderCount(0);
        when(projects.selectById(42L)).thenReturn(project);
        var beans = new StaticListableBeanFactory();
        var provider = new ProjectBizViewProvider(projects, beans.getBeanProvider(PluginStateResolver.class));

        assertNull(provider.getBizView("42", 102L));
        var fields = provider.getBizView("42", 101L).getFields();
        assertEquals(List.of("项目名称", "项目金额", "立项日期", "开标时间", "参标单位数", "责任人", "责任部门", "备注"),
                fields.stream().map(WfBizViewField::getLabel).toList());
        assertEquals(WfBizViewField.Format.CNY, fields.get(1).getFormat());
        assertEquals("6666.00", fields.get(1).getValue());
        assertEquals(new WfBizViewField("立项日期", "2028-02-29", WfBizViewField.Format.DATE), fields.get(2));
        String seconds = String.valueOf(project.getBidOpeningTime().atZone(ZoneId.systemDefault()).toEpochSecond());
        assertEquals(new WfBizViewField("开标时间", seconds, WfBizViewField.Format.DATETIME), fields.get(3));
        assertEquals(new WfBizViewField("参标单位数", "0", WfBizViewField.Format.INTEGER), fields.get(4));
        project.setTotalAmount(null);
        project.setProjectDate(null);
        project.setBidOpeningTime(null);
        project.setBidderCount(null);
        assertTrue(provider.getBizView("42", 101L).getFields().subList(1, 5)
                .stream().allMatch(field -> field.getValue() == null));
    }

    @Test
    void previewsApprovalDetailsWithoutRequiringAnAttachmentOrDocumentRenderer() {
        BizProjectMapper projects = mock(BizProjectMapper.class);
        BizProject project = new BizProject();
        project.setProcessInstanceId(101L);
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        project.setCreateTime(LocalDateTime.of(2026, 12, 23, 10, 9));
        when(projects.selectById(42L)).thenReturn(project);
        var beans = new StaticListableBeanFactory();
        var provider = new ProjectBizViewProvider(projects, beans.getBeanProvider(PluginStateResolver.class));
        try (var labels = mockStatic(DictLabelUtils.class)) {
            labels.when(() -> DictLabelUtils.resolveOrDefault(ProjectResponse.STATUS_DICT_TYPE,
                    project.getApproveStatus(), project.getApproveStatus())).thenReturn("审批中");
            var view = provider.getBizView("42", 101L);
            assertNull(view.getAttachmentRef());
            assertFalse(view.isPreviewEnabled());
            var fields = view.getDetailSections().getFirst().fields();
            assertEquals(new WfBizViewField("审批状态", "审批中"), fields.getFirst());
            assertEquals(WfBizViewField.Format.DATETIME, fields.get(1).getFormat());
            assertEquals(String.valueOf(project.getCreateTime().atZone(ZoneId.systemDefault()).toEpochSecond()),
                    fields.get(1).getValue());
            assertNull(fields.getLast().getValue());
        }
    }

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
