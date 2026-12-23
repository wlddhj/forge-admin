package com.forge.modules.workflow.framework.instance;

import java.time.LocalDateTime;

/** 实例和当前人工任务的查询投影。无任务时保留实例行，actorId 只可能为本人或空。 */
public record ApprovalEntryRow(Long instanceId, String businessKey, String processNo, LocalDateTime endTime,
                               String currentNodeName, Long taskId, String taskName, LocalDateTime createTime,
                               String actorId) {}
