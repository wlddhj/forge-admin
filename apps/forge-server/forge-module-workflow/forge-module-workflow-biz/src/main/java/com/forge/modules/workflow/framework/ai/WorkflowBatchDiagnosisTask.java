package com.forge.modules.workflow.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.SequentialAgentTask;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.service.WfProcessDiagnosisService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 批量复用现有实例诊断，每条完成后保存证据。恢复时从第一条未完成的实例继续。 */
@Component
@RequiredArgsConstructor
public class WorkflowBatchDiagnosisTask implements AgentTaskDefinition<WorkflowBatchDiagnosisTask.Input,
        WorkflowBatchDiagnosisTask.Report, WorkflowBatchDiagnosisTask.Report> {
    public static final String CODE = "workflow-batch-diagnosis";
    public static final String SCOPE = "instances";
    public static final int MAX_INSTANCES = 10;

    private final WfProcessInstanceService instances;
    private final WfProcessDiagnosisService diagnosis;
    private final TenantProperties tenants;

    /** 提交顺序决定逐条执行及结果展示顺序。 */
    public record Input(List<Target> targets) {
        public Input { targets = List.copyOf(targets); }
    }

    /** 本次已授权的实例标识及提交时的显示名称。 */
    public record Target(String id, String title) {}

    /** 单个实例的只读诊断结果。 */
    public record Item(Target instance, InstanceDiagnosisResponse diagnosis) {}

    /** 快照和完整结果共用类型，保留已完成实例的所有证据。 */
    public record Report(List<Item> items) {
        public Report { items = List.copyOf(items); }
    }

    @Override public String code() { return CODE; }
    @Override public Class<Input> inputType() { return Input.class; }
    @Override public Class<Report> checkpointType() { return Report.class; }
    @Override public Class<Report> resultType() { return Report.class; }

    @Override
    public Set<String> permissions(String scope) {
        if (!SCOPE.equals(scope)) throw new BusinessException(404, "流程批量诊断范围不存在");
        return Set.of("workflow:instance:query", "workflow:callback:query");
    }

    @Override
    public void authorize(String scope) {
        var user = UserContext.get();
        if (!WorkflowPermissionSupport.hasWorkflowAdminRole() && (user == null || !user.isPlatformAdmin())) {
            throw new BusinessException(403, "仅工作流管理员可排查流程异常");
        }
        if (Boolean.TRUE.equals(tenants.getEnable())
                && (TenantContextHolder.getTenantId() == null || TenantContextHolder.isIgnore())) {
            throw new BusinessException(403, "缺少有效的租户查询范围");
        }
    }

    /** 同一操作者仅允许一批实例在运行。 */
    @Override public String activeGroup(String scope, String subject) { return "batch"; }

    /** 同一组实例沿用首次任务的展示顺序和快照。 */
    @Override
    public List<String> submissionIdentity(Input input) {
        return input.targets().stream().map(Target::id).sorted().toList();
    }

    /** 入队前按当前租户逐条校验实例可见性，去重并保留顺序。 */
    public Input prepare(List<Long> ids) {
        authorize(SCOPE);
        var targets = ids.stream().distinct().map(id -> instances.getInstanceById(id.toString()))
                .map(instance -> new Target(instance.getId(), Objects.toString(instance.getInstanceTitle(), instance.getProcessDefinitionName())))
                .toList();
        return new Input(targets);
    }

    @Override
    public Report execute(Input input, Context<Report> context) {
        var saved = context.checkpoint();
        if (context.completed() != (saved == null ? 0 : saved.items().size())) {
            throw new IllegalStateException("流程诊断检查点与记录进度不匹配");
        }
        return SequentialAgentTask.run(input.targets(), new Report(List.of()), context,
                (index, target) -> "正在诊断第 " + (index + 1) + " 个流程实例",
                (index, target, report) -> {
                    var items = new ArrayList<>(report.items());
                    items.add(new Item(target, diagnosis.diagnose(target.id())));
                    return new Report(items);
                });
    }
}
