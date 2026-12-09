package com.forge.modules.ai.agent.tools;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.api.agent.AssistantTodoSource;
import com.forge.modules.ai.api.agent.AssistantTodoSource.TodoItem;
import com.forge.modules.ai.api.agent.AssistantTodoSource.TodoPage;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.service.AiAgentRunService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MyTodosToolTest {

    @Test
    void returnsTotalsBySourceAndSkipsUnauthorizedWorkflowQuery() {
        var workflow = mock(AssistantTodoSource.class);
        when(workflow.sourceName()).thenReturn("流程待办");
        when(workflow.allowed()).thenReturn(true, false);
        when(workflow.pending(5)).thenReturn(new TodoPage(8, List.of(new TodoItem("采购申请", "审核", null))));
        var runs = mock(AiAgentRunService.class);
        var todo = new AiAgentTodo();
        todo.setTitle("确认合同标题");
        todo.setContent("审批参数");
        when(runs.pageMyPendingTodoSummaries(5)).thenReturn(new Page<AiAgentTodo>(1, 5, 6).setRecords(List.of(todo)));
        var tool = new MyTodosTool(List.of(workflow), runs);

        var result = tool.read();
        var sections = JsonMapper.shared().valueToTree(result.modelData());
        assertEquals(8, sections.get(0).get("total").intValue());
        assertEquals("采购申请", sections.get(0).get("items").get(0).get("title").asString());
        assertEquals(6, sections.get(1).get("total").intValue());
        assertEquals("确认合同标题", sections.get(1).get("items").get(0).get("title").asString());
        assertFalse(sections.toString().contains("审批参数"));
        assertFalse(result.summary().contains("确认合同标题"));

        var restricted = JsonMapper.shared().valueToTree(tool.read().modelData());
        assertFalse(restricted.get(0).get("available").booleanValue());
        assertTrue(restricted.get(0).get("total").isNull());
        assertEquals(6, restricted.get(1).get("total").intValue());
        verify(workflow, times(1)).pending(5);
    }
}
