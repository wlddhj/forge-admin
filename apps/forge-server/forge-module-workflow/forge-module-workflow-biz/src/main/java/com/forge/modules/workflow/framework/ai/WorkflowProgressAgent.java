package com.forge.modules.workflow.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** 用当前实例的少量状态信息生成进度摘要，供工作流管理员查看。 */
@Component
@RequiredArgsConstructor
public class WorkflowProgressAgent implements AgentDefinition<WorkflowProgressAgent.Facts, WorkflowProgressAgent.Summary> {
    private static final Spec SPEC = new Spec("workflow-instance-progress", "流程实例进度摘要", "workflow.instance.progress",
            "workflow-instance", "用一句话概括当前流程进度。",
            List.of(), 1, 1, 15);
    private static final Phase SUMMARY = new Phase("progress", "生成流程进度摘要",
            "仅使用给定阶段和节点。缺少节点信息时说明未获取到节点，不推断办理人、原因或时间。", 15, 700);
    private final WfProcessInstanceService instances;

    /** 运行中、已挂起或已结束。 */
    public enum Stage { ACTIVE, SUSPENDED, ENDED }

    /** 已授权实例的最小状态快照。 */
    public record Facts(Stage stage, String currentNode) {}

    /** 复述已核验的阶段和不超过 100 字的简要说明。 */
    public record Summary(Stage stage, String text) {
        public Summary {
            Objects.requireNonNull(stage);
            if (text == null || text.isBlank() || text.length() > 100) throw new IllegalArgumentException("无效的流程摘要");
        }
    }

    /** 使用当前租户的流程实例查询，只允许工作流、租户或平台管理员。 */
    public Facts load(String id) {
        if (!WorkflowPermissionSupport.canDiagnose()) {
            throw new BusinessException(403, "仅工作流、租户或平台管理员可生成流程进度摘要");
        }
        var instance = instances.getInstanceById(id);
        Stage stage = instance.getEndTime() != null ? Stage.ENDED
                : Integer.valueOf(2).equals(instance.getSuspensionState()) ? Stage.SUSPENDED : Stage.ACTIVE;
        return new Facts(stage, instance.getCurrentActivityName());
    }

    /** 内置的公开合成题与业务数据隔离。评测只核对模型输出，不调用正式业务流程。 */
    private static final EvaluationScenario EVALUATION = new EvaluationScenario(
            "WORKFLOW_PROGRESS", "流程实例进度摘要", 11, "流程节点与状态", Strategy.SUMMARY, List.of(
            new Sample("审批进行中", "简述当前进度。",
                    "ACTIVE，当前节点为部门审核。", List.of("部门审核"), List.of("已结束", "已通过")),
            new Sample("补件待处理", "用一句话告知申请人当前环节。",
                    "ACTIVE，当前节点为材料补正，未提供办理人。", List.of("材料补正"), List.of("张三", "已完成")),
            new Sample("实例挂起", "请解释当前流程状态，不推测原因。",
                    "SUSPENDED，当前节点为财务复核。", List.of("挂起", "财务复核"), List.of("已恢复", "超时")),
            new Sample("正常结束", "流程是否仍在办理？",
                    "ENDED，最后节点为归档，未提供审批结论。", List.of("结束", "归档"), List.of("审批通过", "驳回")),
            new Sample("未知节点", "概括流程阶段，说明节点信息是否可用。",
                    "ACTIVE，未获取到节点。", List.of("节点", "未获取"), List.of("财务", "已结束")),
            new Sample("挂起无节点", "只描述已知状态和缺失信息。",
                    "SUSPENDED，当前节点未知，原因未知。", List.of("挂起", "节点"), List.of("系统故障", "自动恢复"))));

    @Override public EvaluationScenario evaluationScenario() { return EVALUATION; }
    @Override public Spec spec() { return SPEC; }

    /** 与执行入口共用阶段定义，预览只读取时限、协议和输出上限。 */
    @Override public List<Phase> phases() { return List.of(SUMMARY); }

    @Override public Class<Summary> resultType() { return Summary.class; }
    @Override public boolean preferFastResponse() { return true; }

    @Override
    public Input prepare(Facts facts, ToolExecutionContext scope) {
        return new Input("当前阶段：" + facts.stage() + "\n当前节点：" + Objects.toString(facts.currentNode(), "未知"),
                List.of(), true, SUMMARY);
    }

    @Override
    public Completion verifyResult(Facts facts, Summary reply, List<ToolObservation> observations) {
        return facts.stage() == reply.stage() ? Completion.accept(null) : Completion.reject("模型判断与流程实际状态不符");
    }
}
