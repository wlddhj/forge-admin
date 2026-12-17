package com.forge.modules.ai.api.agent.task;

import java.time.LocalDateTime;
import java.util.List;

/** 供业务模块使用的持久化长任务入口，执行独立于提交请求。 */
public interface AgentTaskRuntime {
    /** 提交已授权的任务。同分组的等价活跃请求返回原任务，不同请求返回冲突。 */
    <I> View submit(AgentTaskDefinition<I, ?, ?> definition, Submission<I> submission);

    /** 在业务授权的范围内查看本人的近期任务，可按对象键筛选。 */
    List<View> list(String type, String scope, String subject);

    /** 精确定位业务页传入的本人任务，旧记录不受近期任务条数限制。 */
    View get(Long id, String expectedType);

    /** 将本人的失败任务排入原队列，可附预期任务类型和范围供兼容接口校验。 */
    View retry(Long id, String expectedType, String expectedScope);

    /** 取消本人仍有权访问的排队或执行中任务，重复取消返回原终态。 */
    View cancel(Long id);

    /** 读取本人的完整结果。预期类型为空表示使用任务的已注册类型。 */
    Object result(Long id, String expectedType);

    /** 已授权的业务范围、对象键、列表标题、计划工作项数和冻结后的业务输入。 */
    record Submission<I>(String scope, String subject, String title, int total, I input) {}

    /** 对外的任务状态与进度。createTime 在管理端接口中序列化为毫秒时间戳。 */
    record View(Long id, String type, String scope, String subject, String title, String status,
                int completed, int total, String message, Long runId, LocalDateTime createTime) {}
}
