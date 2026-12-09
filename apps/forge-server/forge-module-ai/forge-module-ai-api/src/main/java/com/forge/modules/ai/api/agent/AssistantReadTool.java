package com.forge.modules.ai.api.agent;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.AgentTool;

import java.util.Map;

/** 通用助手专用的无参只读工具。底座恢复发起人的当前身份后才校验权限、执行查询。 */
public interface AssistantReadTool extends AgentTool {

    /** 在已绑定的发起人上下文内判断业务入口权限，模型编排与实际执行均会校验。 */
    default boolean allowed() {
        return true;
    }

    /** 在当前发起人及租户的上下文内读取数据，并提供可单独记录的摘要。 */
    AgentToolOutput read();

    @Override
    default Object execute(Map<String, Object> args) {
        throw new BusinessException(403, "此工具只能在已授权的通用助手中执行");
    }
}
