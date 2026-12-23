package com.forge.modules.demo.bizview;

import com.forge.common.utils.UserContext;
import com.forge.framework.plugin.guard.PluginStateResolver;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.demo.plugin.DemoPluginDescriptor;
import com.forge.modules.workflow.dto.bizview.WfBizViewData;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.spi.WfBizViewProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 项目立项业务单据视图提供方（businessKey 前缀 project:）。
 * <p>
 * 只提供审批摘要和当前绑定的立项预览地址，详情由立项模块的只读组件展示。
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
        return WorkflowPermissionSupport.hasAuthority("demo:project:query")
                && pluginEnabled() && boundProject(bizId, instanceId) != null;
    }

    // 工作流控制器没有项目插件注解，进入业务审批和提供预览地址前都复核当前租户的启用状态。
    private boolean pluginEnabled() {
        PluginStateResolver plugins = pluginStates.getIfAvailable();
        Long tenant = TenantContextHolder.getTenantId();
        if (tenant == null && UserContext.get() != null) {
            tenant = UserContext.get().getTenantId();
        }
        return plugins == null || (tenant != null && plugins.isEnabled(tenant, DemoPluginDescriptor.PLUGIN_CODE));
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
                .previewUrl(pluginEnabled() ? "/demo/project/preview/" + bizId + "/" + instanceId : null)
                .build();
    }
}
