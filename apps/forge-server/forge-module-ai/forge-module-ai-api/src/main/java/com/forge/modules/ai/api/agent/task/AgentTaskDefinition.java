package com.forge.modules.ai.api.agent.task;

import com.forge.common.exception.BusinessException;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;

/** 业务模块注册一种后台任务。输入、检查点和结果必须是可持久化的 DTO。 */
public interface AgentTaskDefinition<I, C, R> {
    /** 稳定的任务类型编码，部署间保持兼容。 */
    String code();

    /** 仅业务页面发起的任务声明此项，关闭时禁止新建和重试，保持历史读取和在途执行。 */
    default boolean businessEntry() { return false; }

    Class<I> inputType();
    Class<C> checkpointType();
    Class<R> resultType();

    /** 检查点格式版本。未加版本封装的历史快照按 1 读取。 */
    default int checkpointVersion() { return 1; }

    /** 读取已经持久化的快照。更改版本的业务可实现旧格式转换，或沿用明确失败的默认行为。 */
    default C restoreCheckpoint(int storedVersion, String data, Function<String, C> decodeCurrent) {
        if (storedVersion != checkpointVersion()) {
            throw new AgentTaskFailure("旧任务进度与当前版本不兼容，请重新发起", null);
        }
        return decodeCurrent.apply(data);
    }

    /** 校验业务范围并声明该范围的权限码，提交、查询、重试和后台执行共用。 */
    Set<String> permissions(String scope);

    /** 校验当前调用者的额外业务权限，例如角色。后台使用发起人的现有权限。 */
    default void authorize(String scope) {}

    /**
     * 任务中心在核对 permissions 后按类型批量复核业务范围，统计与分页共用结果。
     * 默认沿用逐项授权。覆盖时必须保持与 authorize 相同的租户和对象可见性。
     */
    default Set<String> visibleScopes(Set<String> scopes) {
        var visible = new HashSet<String>();
        for (String scope : scopes) {
            try {
                authorize(scope);
                visible.add(scope);
            } catch (BusinessException denied) {
                // 单个业务范围失效不能导致其他任务消失。
            }
        }
        return visible;
    }

    /** 同一用户、租户、类型和范围内最多有一项活跃工作的分组。 */
    default String activeGroup(String scope, String subject) { return subject; }

    /** 同分组内判定等价请求所需的字段。默认比较整个输入，显示名称等元数据可由业务剔除。 */
    default Object submissionIdentity(I input) { return input; }

    /** 首次领取到整轮完成的最大秒数。显式重试开启新的时限。 */
    default int timeoutSeconds() { return 900; }

    /** 单步自 progress 开始至 save 的最大秒数。更新进度文字不会延长时限。 */
    default int stepTimeoutSeconds() { return 120; }

    /** 从最近检查点继续。外部调用须设置超时并响应线程中断；写操作使用独立审批命令。 */
    R execute(I input, Context<C> context);

    /** 一次任务尝试的租户、发起人和进度。所有写入仅由当前租约持有者完成。 */
    interface Context<C> {
        Long userId();
        Long tenantId();
        int completed();
        C checkpoint();

        /** 开始一项可能调用外部服务的工作。到期或失去租约且结果未知时，须显式重试。 */
        void progress(String message);

        /** 保存通过验收的快照并结束当前步骤。完成数允许保持不变，例如仅完成目录。 */
        void save(int completed, C checkpoint);
    }
}
