package com.forge.modules.ai.agent.bot;

import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.McpBotTemplate;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/** GitHub 项目巡检的业务决策。工具由岗位按授权逐项执行，模型只接收各类样本是否存在，不能选择服务或改变参数。 */
@Component
public final class GitHubProjectAgent implements McpBotTemplate<GitHubProjectAgent.Conclusion> {
    public static final String CODE = "github-project-inspection";
    private static final Spec SPEC = new Spec(CODE, "GitHub 项目巡检", "bot.github.project", "bot-execution",
            "逐项检查服务身份授权的 GitHub 列表，基于本次抽样选择后续核对方向。", List.of(), 1, 1, 30);
    private static final Phase REVIEW = new Phase("review", "核对项目抽样", """
            每种已查询列表最多一条，未查询的列表不计入。请返回有记录的列表个数 hits 和建议 next。
            有 Issue 样本可选 CHECK_ISSUE，有 PR 样本可选 CHECK_PR，有提交样本可选 CHECK_COMMIT。
            若全部已查询列表都为空，hits 为 0 且 next 必须是 MONITOR。不要推算项目总量或增量。
            """, 30, 512, DecisionProtocol.JSON);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 只能选择有证据的核对方向。MONITOR 仅适用于所有列表均为空的情况。 */
    public enum Next { CHECK_ISSUE, CHECK_PR, CHECK_COMMIT, MONITOR }

    /** hits 为本次非空列表数，不能解释为仓库记录总数。 */
    public record Conclusion(Integer hits, Next next) {}

    @Override public Spec spec() { return SPEC; }
    @Override public List<Phase> phases() { return List.of(REVIEW); }
    @Override public Class<Conclusion> resultType() { return Conclusion.class; }
    @Override public boolean preferFastResponse() { return true; }
    @Override public String sourceName() { return "GitHub 公开仓库"; }
    @Override public Set<String> supportedTools() { return Set.of("list_issues", "list_pull_requests", "list_commits"); }

    /** 仅开放列表选择。仓库与授权在绑定岗位时确定，草稿不能指定地址和凭据。 */
    @Override
    public DraftProfile draftProfile() {
        return new DraftProfile("每个已选列表仅抽查当前首条。不能据此统计新增量或总量。", 0,
                List.of(new ListOption("list_issues", "Issue 列表"), new ListOption("list_pull_requests", "PR 列表"),
                        new ListOption("list_commits", "提交记录")),
                "标明哪些列表有记录，优先建议核对一项有样本的内容。全部为空时继续观察。");
    }

    @Override
    public Application application() {
        return new Application(SPEC.name(), "绑定本租户服务身份，定时查看公开仓库的 Issue、PR 或提交样本。",
                Set.of("ai:bot:query", "ai:bot:edit", "ai:bot:identity", "ai:mcp:query", "ai:mcp:manage"));
    }

    @Override
    public Input prepare(Inspection input, ToolExecutionContext scope) {
        // 永远不将用户可控的仓库名、标题、提交消息或任何 GitHub 正文拼入提示。
        var prompt = new StringBuilder("请核对以下项目抽样。");
        for (var item : input.snapshot().items()) {
            prompt.append(label(item.tool())).append(item.reference() == null ? "为空。" : "有记录。");
        }
        return new Input(prompt.toString(), List.of(), true, REVIEW);
    }

    @Override
    public Completion verifyResult(Inspection input, Conclusion result, List<ToolObservation> observations) {
        var items = input.snapshot().items();
        var hits = items.stream().filter(i -> i.reference() != null).map(Item::tool).toList();
        if (items.isEmpty() || !observations.isEmpty() || result.hits() == null || result.hits() != hits.size()
                || result.next() == null || !switch (result.next()) {
                    case MONITOR -> hits.isEmpty();
                    case CHECK_ISSUE -> hits.contains("list_issues");
                    case CHECK_PR -> hits.contains("list_pull_requests");
                    case CHECK_COMMIT -> hits.contains("list_commits");
                }) return Completion.reject("建议与本次 GitHub 查询结果不一致");
        return Completion.accept("已核对 GitHub 项目抽样");
    }

    /** 在本地生成仅负责人可见的纯文本，标明重试所属窗口及本次采样时间，不把头部样本当作窗口内新增量。 */
    @Override
    public String draft(Inspection input, AgentOutcome<Conclusion> outcome) {
        var snapshot = input.snapshot();
        var result = outcome.value();
        var body = new StringBuilder("GitHub 项目巡检 · ").append(snapshot.resource())
                .append("\n调度窗口 ").append(TIME.format(input.windowTime())).append(" · 采样时间 ").append(TIME.format(input.sampledAt()))
                .append("\n每个授权列表仅取当前首条，不能据此推算新增量或总量。\n");
        for (var item : snapshot.items()) {
            body.append("\n").append(label(item.tool())).append("  ")
                    .append(item.reference() == null ? "暂无记录" : item.reference());
            if (!item.title().isBlank()) body.append("  ").append(item.title());
        }
        return body.append("\n\n核对建议  ").append(switch (result.next()) {
            case CHECK_ISSUE -> "查看该 Issue 的优先级与处理进度。";
            case CHECK_PR -> "查看该 PR 的评审进度与检查结果。";
            case CHECK_COMMIT -> "查看该次提交的变更范围与测试结果。";
            case MONITOR -> "本次查询均未返回记录，按计划继续观察。";
        }).toString();
    }

    private static String label(String tool) {
        return switch (tool) {
            case "list_issues" -> "Issue";
            case "list_pull_requests" -> "PR";
            case "list_commits" -> "提交";
            default -> throw new IllegalArgumentException("不支持的巡检来源");
        };
    }
}
