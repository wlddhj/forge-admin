package com.forge.modules.ai.agent.task;

import com.forge.modules.ai.entity.AiAgentTask;

import java.util.Objects;
import java.util.function.Supplier;

/** 一次同步后台任务可派生多个业务运行。只传递已领取的任务坐标，不向其他线程传播。 */
public final class TaskRunLink {
    private record Parent(Long tenant, Long user, Long id) {}
    private static final ThreadLocal<Parent> CURRENT = new ThreadLocal<>();

    private TaskRunLink() {}

    /** 只在处理器执行期间绑定。异常、中断、工作线程复用和嵌套调用都要恢复原上下文。 */
    static <T> T execute(AiAgentTask task, Supplier<T> handler) {
        var previous = CURRENT.get();
        CURRENT.set(new Parent(task.getTenantId(), task.getUserId(), task.getId()));
        try {
            return handler.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    /** 只关联发起人与租户均一致的业务运行，外部请求不能指定所属任务。 */
    public static Long parentId(Long tenant, Long user) {
        var parent = CURRENT.get();
        return parent != null && Objects.equals(parent.tenant(), tenant) && Objects.equals(parent.user(), user)
                ? parent.id() : null;
    }
}
