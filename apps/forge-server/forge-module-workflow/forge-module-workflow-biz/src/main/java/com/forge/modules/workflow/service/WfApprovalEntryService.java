package com.forge.modules.workflow.service;

import com.aizuda.bpm.engine.core.enums.TaskType;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.SecurityUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.workflow.dto.instance.ApprovalEntryResponse;
import com.forge.modules.workflow.dto.instance.ApprovalEntryResponse.Task;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.instance.ApprovalEntryRow;
import com.forge.modules.workflow.framework.task.TaskResponseAssembler;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
import com.forge.modules.workflow.service.bizview.WfBizViewService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 业务单据审批入口。只有当前分配到本人的人工任务可直接办理，查看、候选和管理权限不代表本人待办。 */
@Service
@RequiredArgsConstructor
public class WfApprovalEntryService {
    // 驳回、退回、拿回后的活动任务保留动作类型。再按参与方式排除回到发起人的补交任务。
    private static final List<Integer> ENTRY_TASK_TYPES = Stream.concat(
            TaskResponseAssembler.HUMAN_APPROVAL_TYPES.stream(),
            Stream.of(TaskType.reject, TaskType.rejectJump, TaskType.reApproveJump, TaskType.reclaim,
                    TaskType.withdraw, TaskType.jump, TaskType.routeJump, TaskType.triggerJump)
                    .map(TaskType::getValue)).toList();

    private final WfInstanceQueryMapper instances;
    private final WfBizViewService bizViews;
    private final TenantProperties tenants;

    /** 列表提示只反映查询时刻，打开与提交均按最新任务重新判定。 */
    public record Summary(String businessKey, String processNo, String currentNodeName, boolean pendingForMe) {}

    /** 点击编号时核对实例侧业务键和业务侧绑定。未传期望键的调用仍须通过单据模块校验。 */
    public ApprovalEntryResponse resolve(Long instanceId, String expectedKey) {
        String user = caller();
        List<ApprovalEntryRow> rows = rows(List.of(instanceId), null, user);
        if (rows.isEmpty()) {
            throw unavailable();
        }
        ApprovalEntryRow instance = rows.getFirst();
        if ((expectedKey != null && !expectedKey.equals(instance.businessKey()))
                || !bizViews.canOpenApprovalEntry(instance.businessKey(), instanceId)) {
            throw unavailable();
        }
        boolean authorized = canComplete();
        Map<Long, Task> tasks = new LinkedHashMap<>();
        boolean missing = false;
        for (ApprovalEntryRow row : rows) {
            if (row.taskId() == null || !user.equals(row.actorId())) continue;
            if (!authorized) {
                missing = true;
                continue;
            }
            tasks.putIfAbsent(row.taskId(), new Task(row.taskId().toString(), row.taskName(), row.createTime()));
        }
        return new ApprovalEntryResponse(instanceId.toString(), instance.endTime() != null, missing,
                List.copyOf(tasks.values()));
    }

    /** 只在业务单据列表已校验业务权限后调用。一次批查当前页，未绑定或无实例查询权限时不读取工作流。 */
    public Map<Long, Summary> summaries(List<Long> instanceIds) {
        if (instanceIds.isEmpty() || !WorkflowPermissionSupport.hasAuthority("workflow:instance:query")) {
            return Map.of();
        }
        String user = caller();
        boolean authorized = canComplete();
        Map<Long, Summary> result = new LinkedHashMap<>();
        rows(instanceIds, null, user).stream().collect(Collectors.groupingBy(ApprovalEntryRow::instanceId))
                .forEach((id, group) -> {
                    ApprovalEntryRow first = group.getFirst();
                    String nodes = group.stream().map(ApprovalEntryRow::taskName).filter(Objects::nonNull)
                            .distinct().collect(Collectors.joining("、"));
                    result.put(id, new Summary(first.businessKey(), first.processNo(),
                            nodes.isEmpty() ? first.currentNodeName() : nodes,
                            authorized && group.stream().anyMatch(row -> user.equals(row.actorId()))));
                });
        return result;
    }

    /** 仅供显式筛选“待我审批”时在分页前缩小单据范围，业务前缀由服务端指定。 */
    public List<Long> pendingInstanceIds(String businessPrefix) {
        String user = caller();
        if (!canComplete() || businessPrefix == null || businessPrefix.isBlank()) return List.of();
        return rows(List.of(), businessPrefix, user).stream()
                .filter(row -> row.businessKey().startsWith(businessPrefix) && user.equals(row.actorId()))
                .map(ApprovalEntryRow::instanceId).distinct().toList();
    }

    private List<ApprovalEntryRow> rows(List<Long> ids, String prefix, String user) {
        return instances.selectApprovalEntries(ids, prefix, user, ENTRY_TASK_TYPES);
    }

    private String caller() {
        Long user = SecurityUtils.getCurrentUserId();
        if (user == null || !WorkflowPermissionSupport.hasAuthority("workflow:instance:query")
                || (Boolean.TRUE.equals(tenants.getEnable())
                    && (TenantContextHolder.getTenantId() == null || TenantContextHolder.isIgnore()))) {
            throw unavailable();
        }
        return user.toString();
    }

    private boolean canComplete() {
        return WorkflowPermissionSupport.hasAuthority("workflow:task:query")
                && WorkflowPermissionSupport.hasAuthority("workflow:task:complete");
    }

    private BusinessException unavailable() {
        return new BusinessException(404, "审批记录不存在或不可访问，请刷新列表");
    }
}
