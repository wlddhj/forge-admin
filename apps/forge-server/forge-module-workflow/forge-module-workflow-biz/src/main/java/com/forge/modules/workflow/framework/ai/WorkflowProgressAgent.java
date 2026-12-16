package com.forge.modules.workflow.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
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

    /** 使用当前租户的流程实例查询，只允许工作流或平台管理员。 */
    public Facts load(String id) {
        var user = UserContext.get();
        if (!WorkflowPermissionSupport.hasWorkflowAdminRole() && (user == null || !user.isPlatformAdmin())) {
            throw new BusinessException(403, "仅工作流管理员可生成流程进度摘要");
        }
        var instance = instances.getInstanceById(id);
        Stage stage = instance.getEndTime() != null ? Stage.ENDED
                : Integer.valueOf(2).equals(instance.getSuspensionState()) ? Stage.SUSPENDED : Stage.ACTIVE;
        return new Facts(stage, instance.getCurrentActivityName());
    }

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
