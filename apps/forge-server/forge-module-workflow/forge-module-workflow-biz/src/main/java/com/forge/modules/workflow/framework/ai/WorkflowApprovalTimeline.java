package com.forge.modules.workflow.framework.ai;

import com.forge.modules.workflow.dto.instance.ApprovalDetailResponse;
import com.forge.modules.workflow.dto.instance.ApprovalDetailResponse.ApprovalTask;
import com.forge.modules.workflow.framework.timeline.ApprovalTimelineBuilder;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Evidence;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 当前已授权流程的活动任务和近期审批动作。仅投影判断进度所需的字段。 */
public final class WorkflowApprovalTimeline {
    private static final int MAX_EVENTS_PER_STATE = 5;
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private WorkflowApprovalTimeline() {}

    /** 集合按活动任务优先、近期审批倒序排列。没有活动时间时等待分钟数为空。 */
    public record Entry(String reference, String node, String action, String time, Long waitingMinutes) {
        /** 将核验过的时间和动作显示到现有诊断结果中。 */
        public String finding() {
            String when = time == null ? "" : "（" + time + "）";
            if (action == null) {
                String waited = waitingMinutes == null ? "" : "，已等待 " + waitingMinutes + " 分钟";
                return "待处理节点「" + node + "」" + when + waited + "。";
            }
            return "近期节点「" + node + "」" + when + "记录了动作 " + actionLabel(action) + "。";
        }
    }

    /** 从审批详情计算有限的时间线。评论、表单、人员标识及流程定义不进入模型数据。 */
    public static List<Entry> entries(ApprovalDetailResponse detail, LocalDateTime now) {
        if (detail == null || detail.getNodes() == null) return List.of();
        var events = detail.getNodes().stream().filter(node -> node.getTasks() != null)
                .flatMap(node -> node.getTasks().stream().map(task -> new Event(node.getActivityName(), task)))
                .toList();
        var result = new ArrayList<Entry>();
        events.stream().filter(event -> Integer.valueOf(ApprovalTimelineBuilder.NODE_STATUS_RUNNING).equals(event.task().getStatus()))
                .sorted(Comparator.comparing(event -> event.task().getCreateTime(), Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(MAX_EVENTS_PER_STATE).forEach(event -> {
                    var start = event.task().getCreateTime();
                    Long waiting = start == null ? null : Math.max(0L, Duration.between(start, now).toMinutes());
                    result.add(new Entry("T" + (result.size() + 1), event.label(), null, format(start), waiting));
                });
        events.stream().filter(event -> event.task().getActionType() != null && event.task().getEndTime() != null)
                .sorted(Comparator.comparing((Event event) -> event.task().getEndTime()).reversed())
                .limit(MAX_EVENTS_PER_STATE).forEach(event -> result.add(new Entry("T" + (result.size() + 1),
                        event.label(), event.task().getActionType(), format(event.task().getEndTime()), null)));
        return List.copyOf(result);
    }

    /** 模型读取已核验快照。运行历史只保存计数摘要。 */
    public static Evidence evidence(List<Entry> entries) {
        return new Evidence(Map.of("events", entries), entries, "查到 " + entries.size() + " 条审批时间线记录。");
    }

    private static String format(LocalDateTime time) { return time == null ? null : DISPLAY_TIME.format(time); }

    private static String actionLabel(String action) {
        return switch (action) {
            case "approve" -> "通过";
            case "reject" -> "驳回";
            case "return", "returnBack" -> "退回";
            case "transfer" -> "转办";
            case "delegate" -> "委派";
            default -> action;
        };
    }

    private record Event(String node, ApprovalTask task) {
        String label() {
            String name = Objects.toString(node, "未命名节点").strip();
            return name.substring(0, Math.min(100, name.length()));
        }
    }
}
