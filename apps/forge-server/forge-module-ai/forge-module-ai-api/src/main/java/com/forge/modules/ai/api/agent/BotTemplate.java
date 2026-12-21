package com.forge.modules.ai.api.agent;

import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;

import java.util.List;

/**
 * 随业务模块发布的只读岗位，编码沿用业务 Agent。通过 LocalBotTemplate 或 McpBotTemplate 声明数据来源，
 * 由平台为每次尝试构造 I，只有通过业务核验的 R 才可生成结果。模板不负责调度、授权或发送消息。
 */
public interface BotTemplate<I, R> extends AgentDefinition<I, R> {
    /** 可配置的列表查询。编码与服务身份工具名一致，标题仅供展示。 */
    record ListOption(String code, String label) {}

    /**
     * 草稿向导只接收只读能力的描述。排名来源限定前 N 项，列表来源只能勾选已适配的查询。
     * 示例为公开的分析要求，不读取租户配置、真实样本或模型提示词。
     */
    record DraftProfile(String scope, int maxRank, List<ListOption> lists, String example) {
        public DraftProfile { lists = List.copyOf(lists); }
    }

    /** 仅显式提供受控参数的模板可作为草稿来源。已有第三方模板默认仍只允许直接建岗。 */
    default DraftProfile draftProfile() { return null; }

    /** 巡检必须显式核验本次证据，不能沿用普通生成任务只检查 JSON 结构的默认行为。 */
    @Override
    Completion verifyResult(I input, R result, List<ToolObservation> observations);

    /** 使用本次输入与已核验的证据生成纯文本，不能触发新的查询或写操作。 */
    String draft(I input, AgentOutcome<R> outcome);

    /** 仅可从已核验的业务证据提取数值。默认无升级指标，返回值本身不授予汇报资格。 */
    default Long reportMetric(AgentOutcome<R> outcome) { return null; }
}
