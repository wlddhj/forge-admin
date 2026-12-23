package com.forge.modules.workflow.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.SecurityUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.entity.WfForm;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Item;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Material;
import com.forge.modules.workflow.framework.ai.review.ReviewRules;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Note;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Analysis;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Facts;
import com.forge.modules.workflow.mapper.WfFormMapper;
import com.forge.modules.workflow.mapper.WfInstanceQueryMapper;
import com.forge.modules.workflow.service.bizview.WfBizViewService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.stream.Stream;

/** 本人待办的只读审核。模型调用期间不持有事务，服务没有审批、写变量或存意见的入口。 */
@Service
@RequiredArgsConstructor
public class WfFormReviewService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final TenantProperties tenants;
    private final WfInstanceQueryMapper instances;
    private final WfFormMapper forms;
    private final WfBizViewService bizViews;
    private final WorkflowFormReviewAgent agent;
    private final ObjectProvider<AgentRuntime> runtimes;

    /** 浏览器只回传选中的本次序号，不能自定义提示词和材料。 */
    public record Selection(@NotBlank @Size(max = 64) String version,
                            @NotNull @Size(min = 1, max = 20) List<@NotNull Integer> slots) {}

    /** 采用建议前核对版本，审批意见始终保留在浏览器中。 */
    public record Check(@NotBlank @Size(max = 64) String version) {}

    /** 本地检查和模型追问分开展示。模型摘要只引用服务端已核对的原值。 */
    public record Review(String version, List<Material> fields, List<Note> findings, List<Integer> summarySlots,
                         List<Note> questions, String opinion, Long runId, String message) {}

    private record Snapshot(String version, List<Item> items) {}

    /** 展开即执行本地检查，不运行模型。 */
    public Review inspect(long taskId) {
        return render(load(taskId), null, null, null);
    }

    /** 按审批人明确授权的字段运行一次，服务不可用或输出无依据时保留人工检查结果。 */
    public Review analyze(long taskId, Selection request) {
        Snapshot current = checked(taskId, request.version());
        var selected = current.items().stream().map(Item::material)
                .filter(field -> field.selectable() && request.slots().contains(field.slot())).toList();
        if (selected.isEmpty() || selected.size() > 20 || selected.size() != request.slots().size()) {
            throw new BusinessException(400, "所选字段无效，请重新选择");
        }
        if (selected.stream().mapToInt(field -> field.label().length() + field.value().length()).sum() > 7000) {
            throw new BusinessException(400, "所选内容过长，请减少字段");
        }
        var facts = new Facts(selected, () -> check(taskId, current.version()));
        AgentOutcome<Analysis> outcome = null;
        var runtime = runtimes.getIfAvailable();
        if (runtime != null) {
            try {
                outcome = runtime.runOn(agent, Long.toString(taskId), () -> {
                    facts.recheck().run();
                    return facts;
                });
            } catch (RuntimeException unavailable) {
                // 运行不可用时统一降级。任务失效会在下方再次鉴权时阻断，不能回传旧材料。
            }
        }
        check(taskId, current.version());
        Long runId = outcome == null ? null : outcome.runId();
        if (outcome == null || outcome.status() != AgentOutcome.Status.SUCCEEDED
                || outcome.value() == null || !outcome.value().valid(facts)) {
            return render(current, null, runId, "未获得可核对的 AI 建议，已保留本地检查结果。");
        }
        return render(current, outcome.value(), runId, null);
    }

    /** 采用前再次查询当前归属和单据版本，不保存意见。 */
    public void check(long taskId, String version) {
        checked(taskId, version);
    }

    private Snapshot checked(long taskId, String version) {
        var snapshot = load(taskId);
        if (!snapshot.version().equals(version)) throw new BusinessException(409, "申请材料已更新，请重新审核");
        return snapshot;
    }

    private Snapshot load(long taskId) {
        Long user = SecurityUtils.getCurrentUserId();
        Long tenant = TenantContextHolder.getTenantId();
        boolean multi = Boolean.TRUE.equals(tenants.getEnable());
        if (user == null || (multi && (tenant == null || TenantContextHolder.isIgnore()))
                || !WorkflowPermissionSupport.hasAuthority("workflow:task:query")
                || !WorkflowPermissionSupport.hasAuthority("workflow:instance:query")
                || !WorkflowPermissionSupport.hasAuthority("workflow:task:complete")) throw unavailable();
        long owner = multi ? tenant : 1L;
        var row = instances.selectReviewTask(taskId, owner, Long.toString(owner), user.toString(),
                WfApprovalEntryService.ENTRY_TASK_TYPES);
        if (row == null) throw unavailable();
        List<Item> items;
        String source;
        if (Integer.valueOf(10).equals(row.formType()) && row.formId() != null
                && WorkflowPermissionSupport.hasAuthority("workflow:form:query")) {
            var form = forms.selectOne(new QueryWrapper<WfForm>().eq("tenant_id", owner).eq("id", row.formId()));
            if (form == null || !Integer.valueOf(0).equals(form.getStatus())) throw unavailable();
            items = ReviewMaterials.fromForm(form, row.variableJson());
            source = WorkflowFormFields.version(form);
        } else if (Integer.valueOf(20).equals(row.formType())) {
            var fields = bizViews.reviewFields(row.businessKey(), row.instanceId());
            if (fields.isEmpty()) throw unavailable();
            items = ReviewMaterials.fromSummary(fields);
            source = DigestUtil.sha256Hex(JSON.writeValueAsString(fields));
        } else {
            throw unavailable();
        }
        // 纳入分配行和完整来源，避免转回本人、替换附件或截断文本末尾变化后继续使用旧版本。
        String version = DigestUtil.sha256Hex(JSON.writeValueAsString(List.of(owner, user, row, source)));
        return new Snapshot(version, items);
    }

    private BusinessException unavailable() {
        return new BusinessException(404, "待办或申请材料不可访问，请刷新任务");
    }

    private Review render(Snapshot snapshot, Analysis analysis, Long runId, String message) {
        var fields = snapshot.items().stream().map(Item::material).toList();
        var findings = ReviewRules.inspect(snapshot.items());
        var summary = analysis == null ? List.<Integer>of() : analysis.summarySlots();
        var questions = analysis == null ? List.<Note>of() : analysis.questions();
        // 意见仅包含需要澄清的完整句子。无异常时不代写“同意”，已有文字由页面保留。
        var opinion = new StringBuilder();
        for (var note : Stream.concat(findings.stream(), questions.stream()).toList()) {
            if (opinion.length() + note.text().length() + (opinion.isEmpty() ? 0 : 1) > 500) break;
            if (!opinion.isEmpty()) opinion.append('\n');
            opinion.append(note.text());
        }
        return new Review(snapshot.version(), fields, findings, summary, questions, opinion.toString(), runId, message);
    }
}
