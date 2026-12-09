package com.forge.modules.ai.agent.tools;

import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.api.agent.AssistantTodoSource;
import com.forge.modules.ai.api.agent.AssistantTodoSource.TodoItem;
import com.forge.modules.ai.service.AiAgentRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 汇总当前发起人已分配且待处理的流程任务和 Agent 待办。 */
@Component
@RequiredArgsConstructor
class MyTodosTool implements AssistantReadTool {

    private static final int LIMIT = 5;
    private static final AgentToolDefinition DEFINITION = AgentToolDefinition.assistantLookup(
            "my_todos", "我的待办", "ai",
            "查询你本人待处理的流程待办和 Agent 待办。各来源返回总数和最多五条最近待办。"
                    + "来源不可查询时标明权限限制。");

    private final List<AssistantTodoSource> sources;
    private final AiAgentRunService runs;

    @Override
    public AgentToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public AgentToolOutput read() {
        List<Section> sections = new ArrayList<>();
        for (var source : sources) {
            if (source.allowed()) {
                var page = source.pending(LIMIT);
                sections.add(new Section(source.sourceName(), true, page.total(), page.items()));
            } else {
                sections.add(new Section(source.sourceName(), false, null, List.of()));
            }
        }
        var page = runs.pageMyPendingTodoSummaries(LIMIT);
        var agent = page.getRecords().stream()
                .map(todo -> new TodoItem(todo.getTitle(), null, todo.getCreateTime())).toList();
        sections.add(new Section("Agent 待办", true, page.getTotal(), agent));
        return new AgentToolOutput(sections, null, "已汇总当前用户可查询的待办");
    }

    /** 无权读取的来源只提供可见性标识，保留来源之间独立的总数。 */
    record Section(String source, boolean available, Long total, List<TodoItem> items) {}
}
