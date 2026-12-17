package com.forge.modules.ai.dto.response;

import lombok.Data;

/**
 * Agent 运行数据清理结果统计
 */
@Data
public class CleanupResultResponse {

    private long runDeleted;

    private long stepDeleted;

    private long todoDeleted;

    private long checkpointDeleted;

    /** 本次已清理的过期终态后台任务数。 */
    private long taskDeleted;

    /** 按任务保留期单独清理的历史事件数。 */
    private long taskEventDeleted;

    private long conversationDeleted;

    private long messageDeleted;

    private long durationMs;
}
