package com.forge.modules.ai.api.agent;

import java.util.function.Supplier;

/** 在负责人最新业务权限下读取一个本地只读工具，模板将查询绑定到本次业务运行。 */
public interface LocalBotTemplate<R> extends BotTemplate<LocalBotTemplate.Access, R> {
    /** 仅在当前尝试内有效。启动回调关联运行号，读取回调恢复并复核负责人权限。 */
    record Access(RunGuard guard, Supplier<AgentToolOutput> read) {}

    /** 汇报候选人所需的业务权限、展示名与可选升级指标。metricLabel 为空时只开放常规汇报。审批、投递和打开时还要复核真实工具权限。 */
    record Report(String permission, String permissionLabel, String metricLabel) {
        public Report {
            if (permission == null || permission.isBlank() || permissionLabel == null || permissionLabel.isBlank()
                    || metricLabel != null && metricLabel.isBlank()) {
                throw new IllegalArgumentException("岗位汇报需要有效的业务权限及显示名称");
            }
        }
    }

    /** 唯一的只读业务来源，执行与读取历史结果时均须复核。 */
    AssistantReadTool sourceTool();

    /** 默认结果仅本人可见。支持站内审批汇报的模板必须显式声明业务权限。 */
    default Report report() { return null; }

    /** 由已冻结的纯文本草稿生成收件正文，不允许重新查询或调用模型。 */
    default String delivered(String draft) { return draft; }

    @Override
    default RunGuard guard(Access input) { return input.guard(); }
}
