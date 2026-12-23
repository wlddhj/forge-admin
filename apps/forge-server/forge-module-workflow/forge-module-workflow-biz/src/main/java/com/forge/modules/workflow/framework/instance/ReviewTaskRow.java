package com.forge.modules.workflow.framework.instance;

/** 本人活动人工任务的审核来源。actorRowId 记录本次分配，转办后再转回也应丢弃旧意见。 */
public record ReviewTaskRow(Long taskId, Long actorRowId, Long instanceId, Long processId, String businessKey,
                            Integer formType, Long formId, String variableJson) {}
