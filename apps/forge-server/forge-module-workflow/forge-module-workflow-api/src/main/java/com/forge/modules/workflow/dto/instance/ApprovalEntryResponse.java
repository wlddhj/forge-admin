package com.forge.modules.workflow.dto.instance;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 业务单据点击审批编号后可打开的本人任务。空列表表示只能查看该实例，查询失败不返回此响应。
 * @param ended 实例已结束，业务表终态可能仍在异步回写
 * @param missingTaskPermission 本人有当前审批，但缺少任务查询或完成权限
 */
public record ApprovalEntryResponse(String instanceId, boolean ended, boolean missingTaskPermission,
                                    List<Task> tasks) {

    /** 同一人可能同时在多个分支办理，按活动任务 ID 区分，同名节点按到达时间辅助识别。 */
    public record Task(String taskId, String taskName, LocalDateTime createTime) {}
}
