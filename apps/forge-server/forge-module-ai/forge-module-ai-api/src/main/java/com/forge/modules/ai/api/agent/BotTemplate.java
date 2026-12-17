package com.forge.modules.ai.api.agent;

import java.util.function.Supplier;

/**
 * 随业务模块发布的只读岗位。编码、工具和执行上限由业务 Agent 声明，租户只配置巡检节奏。
 * R 表示已验证的模型结论，汇报只能由模板依据真实证据生成。
 */
public interface BotTemplate<R> extends AgentDefinition<BotTemplate.Access, R> {

    /** 仅在当前尝试内有效。启动回调关联运行号，读取回调在工具线程恢复并复核负责人权限。 */
    record Access(RunGuard guard, Supplier<AgentToolOutput> read) {}

    /** 唯一数据来源由模板固定，业务工具只暴露其最小投影，执行与读取草稿均按来源复核权限。 */
    AssistantReadTool sourceTool();

    /** 将通过验收的证据和结论转成纯文本草稿，禁止执行写操作或发送消息。 */
    String draft(AgentOutcome<R> outcome);

    /** 提取已经通过工具证据校验的异常指标，未定义指标时不允许配置数值升级。 */
    default Long reportMetric(AgentOutcome<R> outcome) { return null; }

    @Override
    default RunGuard guard(Access input) {
        return input.guard();
    }
}
