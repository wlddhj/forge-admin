package com.forge.modules.ai.api.agent.task;

import java.util.Set;

/** 业务模块注册一种后台任务。输入、检查点和结果必须是可持久化的 DTO。 */
public interface AgentTaskDefinition<I, C, R> {
    /** 稳定的任务类型编码，部署间保持兼容。 */
    String code();

    Class<I> inputType();
    Class<C> checkpointType();
    Class<R> resultType();

    /** 校验业务范围并声明该范围的权限码，提交、查询、重试和后台执行共用。 */
    Set<String> permissions(String scope);

    /** 校验当前调用者的额外业务权限，例如角色。后台使用发起人的现有权限。 */
    default void authorize(String scope) {}

    /** 同一用户、租户、类型和范围内的并发分组。默认按提交的对象键去重。 */
    default String activeGroup(String scope, String subject) { return subject; }

    /** 从最近的检查点继续执行。只有返回完整结果后任务才会标记成功。 */
    R execute(I input, Context<C> context);

    /** 一次任务尝试的租户、发起人和进度。所有写入仅由当前租约持有者完成。 */
    interface Context<C> {
        Long userId();
        Long tenantId();
        int completed();
        C checkpoint();

        /** 更新可展示的进度提示并续租。每个耗时阶段开始前调用，单阶段须在租约内完成。 */
        void progress(String message);

        /** 同时保存已验收的进度和可恢复的快照。完成数允许保持不变，例如仅完成目录。 */
        void save(int completed, C checkpoint);
    }
}
