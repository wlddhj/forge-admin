package com.forge.modules.ai.api.agent;

import java.time.LocalDateTime;
import java.util.List;

/** 由业务模块接入「我的待办」，查询当前用户被分配且仍待处理的任务。 */
public interface AssistantTodoSource {

    /** 工具汇总时使用的来源名称。 */
    String sourceName();

    /** 校验当前发起人是否拥有对应待办入口的查询权限。 */
    default boolean allowed() {
        return true;
    }

    /** 返回待办总数和最近的有限条目，沿用业务模块的租户及本人过滤。 */
    TodoPage pending(int limit);

    /** 仅向模型提供用于识别待办的标题、当前事项和创建时间。 */
    record TodoItem(String title, String task, LocalDateTime createdAt) {
        /** 截取展示标题和事项，防止单条记录占满工具结果的上下文。 */
        public TodoItem {
            title = shorten(title, 80);
            task = shorten(task, 45);
        }

        private static String shorten(String text, int limit) {
            if (text == null || text.codePointCount(0, text.length()) <= limit) {
                return text;
            }
            return text.substring(0, text.offsetByCodePoints(0, limit)) + "…";
        }
    }

    /** total 为当前用户在此来源的待办总数，items 为最近的一页。 */
    record TodoPage(long total, List<TodoItem> items) {}
}
