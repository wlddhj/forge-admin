package com.forge.modules.workflow.framework.instance;

/** 同一流程编码的活动实例合计及其显示名称。 */
public record WorkflowBacklogRow(String processKey, String processName, long instanceCount) {}
