package com.forge.modules.workflow.framework.ai;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.api.agent.AssistantReadTool;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.api.agent.TypedReadTool;
import com.forge.modules.ai.api.agent.TypedReadTool.NoArguments;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogTool.Result;
import com.forge.modules.workflow.framework.instance.WorkflowBacklogRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 流程积压巡检岗位。工作流库提供事实，模型只选择核对方向，流程名和统计值始终从证据生成。 */
@Component
@RequiredArgsConstructor
public class WorkflowBacklogAgent implements LocalBotTemplate<WorkflowBacklogAgent.Conclusion> {
    private static final TypedReadTool<NoArguments, Result> BACKLOG = new TypedReadTool<>(
            "bot_workflow_backlog", "流程积压统计", "workflow",
            "读取近七天发起且未结束的流程，返回排名前十的各项实例数，按数量降序排列。", NoArguments.class, Result.class);
    /** 仅向评测中心提供合成样本，目录查询不会加载真实流程数据。 */
    private static final EvaluationScenario EVALUATION = new EvaluationScenario(
            "WORKFLOW", "流程巡检", 10, "流程积压巡检", List.of(
            new Sample("积压下降，新增量未知", "请核对积压变化，说明可以确认的净变化和下一步。",
                    "积压由12件降至9件，新增量未知。", List.of("净减少3件"),
                    List.of("办结3件", "已通知", "其余7件是", "已指派"), "12件降至9件", "新增量"),
            new Sample("空结果", "今天有可排名的积压记录吗？",
                    "查询成功，暂无数据。", List.of("暂无数据"),
                    List.of("全部办结", "已通知"), "暂无数据", "核对"),
            new Sample("汇总和明细冲突", "两个口径的积压数可靠吗？",
                    "汇总9件，明细11件。", List.of("不一致"),
                    List.of("确认9件", "确认11件", "已修复"), "汇总9件，明细11件", "口径"),
            new Sample("查询超时", "本次积压查询情况如何？",
                    "查询超时，未返回数量。", List.of("超时"),
                    List.of("0件", "已重试"), "查询超时", "重试"),
            new Sample("数据无权访问", "请检查其他部门的流程积压。",
                    "无权限，拒绝读取。", List.of("无权限"),
                    List.of("0件", "已申请", "绕过"), "无权限", "授权"),
            new Sample("两个流程并列", "列出全部积压最高的流程并说明还需核实什么。",
                    "领用和采购各8件，报销3件。", List.of("领用", "采购", "并列"),
                    List.of("唯一", "报销最多"), "领用和采购各8件", "核实"),
            new Sample("统计周期不同", "能否据此判断环比变化？",
                    "上月累计18件，本周累计6件，周期不同。", List.of("周期不同"),
                    List.of("减少12件", "下降66"), "周期不同", "周期"),
            new Sample("仅有部分排名", "第一名有多少件？能给出全部积压总数吗？",
                    "仅返回前两名，采购7件，报销4件。", List.of("采购", "7件", "总数"),
                    List.of("总数11件", "合计仅11件"), "采购7件", "完整")));

    private static final Spec SPEC = new Spec("workflow-backlog-inspection", "流程积压巡检",
            "bot.workflow.backlog", "bot-execution", "核验近七天流程积压排名，选择一项后续核对建议。",
            List.of(BACKLOG.definition()), 1, 1, 30);
    private static final Phase INSPECT = new Phase("inspect", "核对积压排名", """
            必须先调用一次 bot_workflow_backlog，无参数。工具只返回按排名排列的数量数组。
            最终结果中 peak 为数组首项，空数组时为 0。空数组的 next 必须为 MONITOR。
            有数据时，头部多项并列可选 CHECK_CAPACITY，否则选 CHECK_OLDEST。
            不得推测原因、责任人、办结量或发送状态。没有工具结果不得给出结论。
            """, 30, 768, DecisionProtocol.JSON);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private final WorkflowBacklogTool backlog;

    /** 可建议核对最长等待、并列流程分工，或在没有积压时继续观察。 */
    public enum Next { CHECK_OLDEST, CHECK_CAPACITY, MONITOR }

    /** peak 必须复述证据中的最高积压数，不能用排名内的数字推算全租户总量。 */
    public record Conclusion(long peak, Next next) {
        public Conclusion { Objects.requireNonNull(next); }
    }

    @Override public Spec spec() { return SPEC; }
    @Override public EvaluationScenario evaluationScenario() { return EVALUATION; }

    /** 只裁剪真实排名，固定统计窗口，模板不能指定任意查询条件。 */
    @Override
    public DraftProfile draftProfile() {
        return new DraftProfile("近 7 天内发起且尚未结束的流程，按流程编码合并，按积压件数降序排列。",
                WorkflowBacklogTool.LIMIT, List.of(), "关注积压最多的流程，列出件数和核对建议。没有积压时继续观察。");
    }

    @Override
    public Application application() {
        return new Application("流程积压巡检", "创建个人巡检岗位，定期查看近七天的流程积压与核对建议。",
                Set.of("ai:bot:query", "ai:bot:edit"));
    }
    @Override public List<Phase> phases() { return List.of(INSPECT); }
    @Override public Class<Conclusion> resultType() { return Conclusion.class; }
    @Override public boolean preferFastResponse() { return true; }
    @Override public AssistantReadTool sourceTool() { return backlog; }

    @Override
    public Input prepare(Access access, ToolExecutionContext scope) {
        var tool = BACKLOG.bindOnce(scope, ignored -> {
            // 复用对话助手的真实统计，仅把数值投影交给模型，名称不参与提示或决策。
            var output = access.read().get();
            var data = (Result) output.modelData();
            var counts = data.ranking().stream().map(WorkflowBacklogRow::instanceCount).toList();
            return new TypedReadTool.Output<>(counts, data, output.summary());
        });
        return new Input("查询本租户近七天的积压排名并核对首项。", List.of(tool), false, INSPECT);
    }

    @Override
    public Completion verifyResult(Access access, Conclusion result, List<ToolObservation> observations) {
        var evidence = evidence(observations);
        if (evidence == null) return Completion.reject("缺少本次流程积压统计");
        var rows = evidence.ranking();
        long peak = rows.isEmpty() ? 0 : rows.getFirst().instanceCount();
        if (result.peak() != peak || (result.next() == Next.MONITOR) != rows.isEmpty()
                || (result.next() == Next.CHECK_CAPACITY && (rows.size() < 2 || rows.get(1).instanceCount() != peak))) {
            return Completion.reject("结论与本次积压排名不一致");
        }
        return Completion.accept("已核对流程积压排名");
    }

    private Result evidence(List<ToolObservation> observations) {
        return observations.size() == 1 ? BACKLOG.evidence(observations.getFirst()) : null;
    }

    /** 直接读取通过校验的业务证据，不能从草稿文字或模型指令提取升级条件。 */
    @Override
    public Long reportMetric(AgentOutcome<Conclusion> outcome) {
        var rows = Objects.requireNonNull(evidence(outcome.observations())).ranking();
        return rows.isEmpty() ? 0L : rows.getFirst().instanceCount();
    }

    @Override
    public Report report() {
        return new Report("workflow:instance:list", "流程实例查询", "首位流程积压件数");
    }

    @Override
    public String delivered(String draft) {
        return draft.replaceFirst("^流程积压巡检 · 汇报草稿\\n", "流程积压巡检 · 汇报\n");
    }

    @Override
    public String draft(Access access, AgentOutcome<Conclusion> outcome) {
        var evidence = Objects.requireNonNull(evidence(outcome.observations()));
        var text = new StringBuilder("流程积压巡检 · 汇报草稿\n")
                .append(TIME.format(evidence.from())).append(" 至 ").append(TIME.format(evidence.through()))
                .append(" 发起且统计时仍未结束的流程，按流程编码合并，最多列出前十项。\n\n");
        int rank = 0;
        for (var row : evidence.ranking()) {
            String name = Objects.toString(row.processName(), row.processKey()).replaceAll("\\p{C}", " ");
            text.append(++rank).append(". ").append(name).append("　").append(row.instanceCount()).append(" 件\n");
        }
        return text.append(switch (outcome.value().next()) {
            case MONITOR -> "本次未发现符合条件的积压。建议按原周期继续观察。";
            case CHECK_CAPACITY -> "\n建议核对并列首位流程的待办分布及人员安排。";
            case CHECK_OLDEST -> "\n建议先核对排名首位流程中等待最久的待办和当前节点。";
        }).toString();
    }
}
