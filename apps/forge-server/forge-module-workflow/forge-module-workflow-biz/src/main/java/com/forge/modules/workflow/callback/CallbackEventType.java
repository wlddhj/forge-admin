package com.forge.modules.workflow.callback;

import com.forge.modules.workflow.entity.WfBusinessCallback;

/**
 * 业务回调契约事件类型（稳定对外契约，与引擎内部枚举解耦）
 *
 * @author forge-admin
 */
public enum CallbackEventType {

    /**
     * 到达节点产生待办（引擎 TaskEventType.create/recreate）
     */
    taskCreated("任务创建"),

    /**
     * 任务办结（引擎 TaskEventType.complete 等）
     */
    taskCompleted("任务办结"),

    /**
     * 实例终态（通过/拒绝/撤销/终止/超时）
     */
    instanceFinished("实例终态");

    private final String label;

    CallbackEventType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /**
     * 判断已启用的订阅是否覆盖本事件和流程。空流程标识表示订阅所有流程。
     */
    public boolean matchesSubscription(WfBusinessCallback callback, String processKey) {
        String eventKey = "," + name() + ",";
        String filter = callback.getProcessKey();
        return ("," + callback.getEvents() + ",").contains(eventKey)
                && (filter == null || filter.isEmpty() || filter.equals(processKey));
    }
}
