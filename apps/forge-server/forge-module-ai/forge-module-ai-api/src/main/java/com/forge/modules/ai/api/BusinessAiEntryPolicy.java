package com.forge.modules.ai.api;

import com.forge.common.exception.BusinessException;

/** 业务用户主动发起 AI 操作的统一准入。历史读取、存量自动执行及办理已指派任务不使用此策略。 */
public interface BusinessAiEntryPolicy {

    /** 每次按当前平台配置判断，调用方仍需校验功能权限和业务归属。 */
    boolean enabled();

    /** 在创建任务、调用模型或更改业务 AI 设置前检查，关闭时拒绝本次新操作。 */
    default void requireEnabled() {
        if (!enabled()) {
            throw new BusinessException(503, "业务 AI 入口当前不可用，请继续手动办理");
        }
    }
}
