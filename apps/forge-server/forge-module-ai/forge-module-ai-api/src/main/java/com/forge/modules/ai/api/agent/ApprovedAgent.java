package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;

import java.util.Optional;
import java.util.Set;

/** 需审批的本地数据库命令。模型只提出建议，由业务代码在已授权资源范围内生成不可变命令。 */
public interface ApprovedAgent<I, R, C> extends AgentDefinition<I, R> {
    /** 命令序列化版本；不兼容的新版本不得执行旧版待办。 */
    int commandVersion();

    /** 持久化命令的 Java 类型。仅冻结执行业务变更需要的字段。 */
    Class<C> commandType();

    /** 复核资源后返回待审批变更及有权办理的用户。无需变更时返回空，运行直接成功结束。 */
    Optional<Proposal<C>> propose(I input, R result, ToolExecutionContext scope);

    /**
     * 在底座的本地事务中复核授权、执行命令、验证业务写入结果。
     * operationId 是重复投递时稳定的操作标识。只有验证成功后才返回可写入运行历史的非空安全摘要。
     * 领域拒绝或执行失败时抛出异常，底座回滚本次事务。
     */
    String execute(long operationId, C command, ToolExecutionContext scope, long approverId);

    /** 候选人为当前租户中的用户 ID，不能由模型提供。 */
    record Proposal<C>(C command, Set<Long> approvers, String detail) {
        public Proposal {
            approvers = Set.copyOf(approvers);
            if (command == null || approvers.isEmpty() || approvers.stream().anyMatch(id -> id <= 0)
                    || detail == null || detail.isBlank()) {
                throw new IllegalArgumentException("写操作必须提供参数、审批人和变更明细");
            }
        }
    }
}
