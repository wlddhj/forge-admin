package com.forge.modules.demo.bizview;

import com.forge.common.utils.UserContext;
import com.forge.framework.plugin.guard.PluginStateResolver;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.demo.dto.ProjectResponse;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.demo.plugin.DemoPluginDescriptor;
import com.forge.modules.system.util.DictLabelUtils;
import com.forge.modules.workflow.dto.bizview.WfBizViewData;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.dto.bizview.WfBizViewSection;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.spi.WfBizViewProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 项目立项业务单据视图提供方（businessKey 前缀 project:）。
 * <p>
 * 无附件时直接查看立项表。审批摘要复用表单字段，详情额外展示业务侧的审批结果和时间。
 *
 * @author forge-admin
 */
@Component
@RequiredArgsConstructor
public class ProjectBizViewProvider implements WfBizViewProvider {

    /** businessKey 前缀（对齐 ProjectApprovalServiceImpl.BUSINESS_KEY_PREFIX 的冒号前段） */
    public static final String BIZ_TYPE = "project";

    private final BizProjectMapper projectMapper;
    private final ObjectProvider<PluginStateResolver> pluginStates;

    @Override
    public String bizType() {
        return BIZ_TYPE;
    }

    @Override
    public boolean canOpenApprovalEntry(String bizId, Long instanceId) {
        // 工作流控制器没有项目插件注解，业务入口额外复核当前操作租户的启用状态。
        PluginStateResolver plugins = pluginStates.getIfAvailable();
        Long tenant = TenantContextHolder.getTenantId();
        if (tenant == null && UserContext.get() != null) {
            tenant = UserContext.get().getTenantId();
        }
        return WorkflowPermissionSupport.hasAuthority("demo:project:query")
                && (plugins == null || (tenant != null && plugins.isEnabled(tenant, DemoPluginDescriptor.PLUGIN_CODE)))
                && boundProject(bizId, instanceId) != null;
    }

    private BizProject boundProject(String bizId, Long instanceId) {
        Long id;
        try {
            id = Long.parseLong(bizId);
        } catch (NumberFormatException e) {
            return null;
        }
        BizProject project = projectMapper.selectById(id);
        return project != null && Objects.equals(instanceId, project.getProcessInstanceId()) ? project : null;
    }

    @Override
    public WfBizViewData getBizView(String bizId, Long instanceId) {
        BizProject project = boundProject(bizId, instanceId);
        if (project == null) {
            return null;
        }

        String status = project.getApproveStatus();
        return WfBizViewData.builder()
                .title(project.getProjectName())
                .text("项目名称", project.getProjectName())
                .cny("项目金额", project.getTotalAmount())
                .date("立项日期", project.getProjectDate())
                .dateTime("开标时间", project.getBidOpeningTime())
                .integer("参标单位数", project.getBidderCount())
                .text("责任人", project.getBizUser())
                .text("责任部门", project.getDeptName())
                .text("备注", project.getRemark())
                .detailSection(new WfBizViewSection("立项审批", List.of(
                        new WfBizViewField("审批状态", DictLabelUtils.resolveOrDefault(
                                ProjectResponse.STATUS_DICT_TYPE, status, status)),
                        WfBizViewField.dateTime("提交时间", project.getCreateTime()),
                        WfBizViewField.dateTime("审批完成时间", project.getApproveTime()))))
                .build();
    }
}
