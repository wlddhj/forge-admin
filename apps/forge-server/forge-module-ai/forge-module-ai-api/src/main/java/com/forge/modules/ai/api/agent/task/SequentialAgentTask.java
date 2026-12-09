package com.forge.modules.ai.api.agent.task;

import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/** 按固定顺序从上次保存的位置继续。领域快照由业务定义，底座会先保存一项再启动下一项。 */
public final class SequentialAgentTask {
    private SequentialAgentTask() {}

    /** 完成并验收当前工作项，返回新的业务状态。执行失败抛异常，由上一次已保存的状态继续。 */
    @FunctionalInterface
    public interface Step<T, C> {
        C execute(int index, T item, C state);
    }

    /** 通过后台任务上下文开始、验收和保存每一步。仅在没有快照时使用 initial。 */
    public static <T, C> C run(List<T> items, C initial, AgentTaskDefinition.Context<C> context,
                               BiFunction<Integer, T, String> message, Step<T, C> step) {
        C checkpoint = context.checkpoint();
        return run(items, context.completed(), checkpoint == null ? initial : checkpoint, (index, item, state) -> {
            context.progress(message.apply(index, item));
            return step.execute(index, item, state);
        }, context::save);
    }

    /** 按零基编号从 completed 开始。工作项顺序必须在重试之间保持不变，保存回调收到已完成总数。 */
    public static <T, C> C run(List<T> items, int completed, C state, Step<T, C> step, BiConsumer<Integer, C> save) {
        if (completed < 0 || completed > items.size()) throw new IllegalArgumentException("任务检查点与工作项不匹配");
        for (int index = completed; index < items.size(); index++) {
            state = Objects.requireNonNull(step.execute(index, items.get(index), state));
            save.accept(index + 1, state);
        }
        return state;
    }
}
