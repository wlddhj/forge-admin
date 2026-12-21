package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.instance.WorkflowBacklogRow;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/** 统计当前租户在近七天发起且当前尚未结束的流程实例。 */
@Component
@RequiredArgsConstructor
public class WorkflowBacklogTool implements AssistantReadTool {

    private static final int DAYS = 7;
    /** 统计查询与模板可选排名共用同一上限。 */
    static final int LIMIT = 10;
    private static final AgentToolDefinition DEFINITION = AgentToolDefinition.assistantLookup(
            "workflow_backlog", "流程积压统计", "workflow",
            "统计当前租户近 7 天内发起且尚未结束的流程实例。同一流程编码的各版本合并，"
                    + "按未结束实例数倒序展示最多十个流程。适用于查询哪些流程积压最多。");

    private final WfInstanceQueryMapper queries;

    @Override
    public AgentToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public boolean allowed() {
        return WorkflowPermissionSupport.hasAuthority("workflow:instance:list");
    }

    @Override
    public AgentToolOutput read() {
        var through = LocalDateTime.now();
        var from = through.minusDays(DAYS);
        var ranking = queries.selectActiveBacklog(from, through, LIMIT);
        return new AgentToolOutput(new Result(from, through, ranking), null, "已查询近 7 天的流程积压排名");
    }

    /** 返回统计窗口和按积压数降序排列的流程。 */
    record Result(LocalDateTime from, LocalDateTime through, List<WorkflowBacklogRow> ranking) {}
}
