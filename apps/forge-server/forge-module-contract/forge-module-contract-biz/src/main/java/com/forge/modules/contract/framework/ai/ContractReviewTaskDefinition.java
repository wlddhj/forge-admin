package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.AgentTaskFailure;
import com.forge.modules.ai.api.agent.task.AgentTaskRuntime;
import com.forge.modules.ai.api.agent.task.SequentialAgentTask;
import com.forge.modules.contract.dto.ContractReviewDtos.Evidence;
import com.forge.modules.contract.dto.ContractReviewDtos.Finding;
import com.forge.modules.contract.dto.ContractReviewDtos.Level;
import com.forge.modules.contract.dto.ContractReviewDtos.Paragraph;
import com.forge.modules.contract.dto.ContractReviewDtos.Report;
import com.forge.modules.contract.dto.ContractReviewDtos.ReportView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 由通用后台任务保存每批已验证发现，重试从未完成的工作项继续。 */
@Component
@RequiredArgsConstructor
public class ContractReviewTaskDefinition implements AgentTaskDefinition<ContractReviewTaskDefinition.Input,
        ContractReviewTaskDefinition.Checkpoint, Report> {
    public static final String CODE = "contract-review";
    private static final String SCOPE_PREFIX = "contract:";
    private static final Pattern SCOPE = Pattern.compile("contract:[1-9][0-9]{0,18}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*[a-zA-Z0-9_]{1,64}\\s*}}");
    private static final Pattern SIGNATURE = Pattern.compile("签字|签名|盖章|签章");
    private static final Pattern SIGNATURE_DATE = Pattern.compile("签署日期|签订日期|日期\\s*[：:]");

    private final ContractReviewSource contracts;
    private final ContractReviewAgent agent;
    private final AgentRuntime runtime;

    /** 持久化此次评审的合同和规则版本，正文由业务模块在执行时按指纹重新加载。 */
    public record Input(Long contractId, String revision, String rulesVersion) {}

    /** 仅保存校验通过的发现，已完成工作项位置由通用任务记录。 */
    public record Checkpoint(List<Finding> findings) {}

    @Override public boolean businessEntry() { return true; }
    @Override public String code() { return CODE; }
    @Override public Class<Input> inputType() { return Input.class; }
    @Override public Class<Checkpoint> checkpointType() { return Checkpoint.class; }
    @Override public Class<Report> resultType() { return Report.class; }

    @Override
    public Set<String> permissions(String scope) {
        contractId(scope);
        return Set.of("contract:contract:list", "contract:contract:review");
    }

    @Override
    public void authorize(String scope) {
        // 通用任务已检查当前用户和租户；再核验任务关联的业务资源仍可访问。
        contracts.requireVisible(contractId(scope));
    }

    /** 批量复核本人评审过的合同，不读取合同正文。 */
    @Override
    public Set<String> visibleScopes(Set<String> scopes) {
        if (scopes.isEmpty()) return Set.of();
        var ids = scopes.stream().map(ContractReviewTaskDefinition::contractId).toList();
        return contracts.visibleIds(ids).stream().map(id -> SCOPE_PREFIX + id).collect(java.util.stream.Collectors.toSet());
    }

    @Override public String activeGroup(String scope, String subject) { return "draft"; }

    /** 只接受同租户已保存草稿；合同名称不写进任务列表，报告按正文和规则指纹区分。 */
    public AgentTaskRuntime.Submission<Input> prepare(Long id) {
        var content = contracts.load(id, true);
        var document = ContractReviewDocument.parse(content.html());
        return new AgentTaskRuntime.Submission<>(SCOPE_PREFIX + id, id.toString(), "合同评审",
                document.workItems().size(), new Input(id, content.revision(), ContractReviewPolicy.VERSION));
    }

    /** 为本人报告提供当前正文位置。内容变化后仅展示历史摘录，避免跳到另一版正文。 */
    public ReportView locate(Long id, Report report) {
        if (!id.equals(report.contractId())) throw new BusinessException(404, "合同评审报告不存在");
        var current = contracts.load(id, false);
        boolean sameContent = current.revision().equals(report.revision());
        boolean stale = !sameContent || !ContractReviewPolicy.VERSION.equals(report.rulesVersion());
        return new ReportView(report, stale, sameContent ? ContractReviewDocument.parse(current.html()).paragraphs() : List.of());
    }

    @Override
    public Report execute(Input input, Context<Checkpoint> context) {
        var content = requireCurrent(input);
        var document = ContractReviewDocument.parse(content.html());
        var items = document.workItems();
        if (context.completed() > 0 && context.checkpoint() == null) {
            throw new AgentTaskFailure("评审进度无法核验，请重新发起", null);
        }
        var initial = new Checkpoint(checkFieldsAndSignature(content, document.paragraphs()));
        var result = SequentialAgentTask.run(items, initial, context,
                (index, item) -> index == items.size() - 1 ? "正在进行全文复核" : "正在评审第 " + (index + 1) + " 批条款",
                (index, item, saved) -> review(input, item, index == items.size() - 1, saved, context));
        requireCurrent(input);
        var findings = result.findings().stream().distinct().sorted(Comparator.comparing(Finding::level)
                .thenComparingInt(f -> f.evidence().isEmpty() ? Integer.MAX_VALUE : f.evidence().getFirst().paragraph())).toList();
        return new Report(input.contractId(), content.versionNo(), content.revision(), input.rulesVersion(), content.policy().label(), findings);
    }

    private Checkpoint review(Input input, List<Paragraph> item, boolean whole, Checkpoint saved, Context<Checkpoint> context) {
        var outcome = runReview(input, item, whole, false);
        boolean timedOut = outcome.failureCode() == AgentFailureCode.MODEL_TIMEOUT;
        if (timedOut || outcome.status() == AgentOutcome.Status.INVALID_OUTPUT) {
            // 同一工作项最多补一次模型请求。更新任务进度沿用原步骤截止时间，已保存的工作项不再执行。
            context.progress(timedOut ? "模型响应超时，正在以精简输出重试本步" : "评审结果校验失败，正在重新核对原文");
            outcome = runReview(input, item, whole, true);
        }
        if (outcome.status() != AgentOutcome.Status.SUCCEEDED || outcome.value() == null) {
            // 保留失败的运行编号，并在任务列表区分模型超时与评审验收失败。
            String message = outcome.failureCode() == AgentFailureCode.MODEL_TIMEOUT
                    ? "本步评审模型响应超时，可从已完成进度重试"
                    : outcome.status() == AgentOutcome.Status.INVALID_OUTPUT
                    ? "本步评审结果校验失败，可从已完成进度重试"
                    : "本步评审未通过，可从已完成进度重试";
            throw new AgentTaskFailure(message, outcome.runId());
        }
        var findings = new ArrayList<>(saved.findings());
        findings.addAll(outcome.value().toFindings(item));
        return new Checkpoint(findings);
    }

    private AgentOutcome<ContractReviewAgent.Reply> runReview(Input input, List<Paragraph> item, boolean whole, boolean compact) {
        return runtime.runOn(agent, input.contractId().toString(), () -> {
            var current = requireCurrent(input);
            return new ContractReviewAgent.ReviewInput(input.contractId(), current.categoryName(), current.policy(), item, whole, compact);
        });
    }

    private ContractReviewSource.Content requireCurrent(Input input) {
        var content = contracts.load(input.contractId(), true);
        if (!content.revision().equals(input.revision()) || !ContractReviewPolicy.VERSION.equals(input.rulesVersion())) {
            throw new AgentTaskFailure("合同正文或评审规则已更新，请重新发起评审", null);
        }
        return content;
    }

    private static List<Finding> checkFieldsAndSignature(ContractReviewSource.Content content, List<Paragraph> paragraphs) {
        var findings = new ArrayList<Finding>();
        if (!content.missing().isEmpty()) {
            findings.add(new Finding(Level.HIGH, "必填字段", "未填字段：" + String.join("、", content.missing()),
                    "请在合同表单中补齐这些字段。", List.of()));
        }
        var placeholders = new ArrayList<Evidence>();
        for (var paragraph : paragraphs) {
            var match = PLACEHOLDER.matcher(paragraph.text());
            if (match.find()) placeholders.add(new Evidence(paragraph.number(), match.group()));
        }
        if (!placeholders.isEmpty()) {
            findings.add(new Finding(Level.HIGH, "未替换占位符", "正文中仍含占位符", "请核对模板字段和合同填写值。", placeholders));
        }
        // 签署版式可能因合同而异，只提示人工核对未识别出的签字/盖章或日期。
        String tail = String.join("\n", paragraphs.subList(Math.max(0, paragraphs.size() - 12), paragraphs.size())
                .stream().map(Paragraph::text).toList());
        if (!SIGNATURE.matcher(tail).find() || !SIGNATURE_DATE.matcher(tail).find()) {
            findings.add(new Finding(Level.MEDIUM, "签署区域", "合同末尾未识别到完整的签署标记",
                    "请核对双方签字或盖章位置及签署日期栏。", List.of()));
        }
        return findings;
    }

    private static Long contractId(String scope) {
        if (scope != null && SCOPE.matcher(scope).matches()) {
            try {
                return Long.valueOf(scope.substring(SCOPE_PREFIX.length()));
            } catch (NumberFormatException invalid) {
                throw new BusinessException(404, "合同评审范围不存在");
            }
        }
        throw new BusinessException(404, "合同评审范围不存在");
    }
}
