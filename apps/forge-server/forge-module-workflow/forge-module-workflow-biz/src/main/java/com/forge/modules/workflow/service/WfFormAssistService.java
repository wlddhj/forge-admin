package com.forge.modules.workflow.service;

import com.aizuda.bpm.engine.core.enums.FlowState;
import com.aizuda.bpm.mybatisplus.mapper.FlwProcessMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.SecurityUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.entity.WfForm;
import com.forge.modules.workflow.entity.WfProcessExt;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Facts;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Suggestion;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields.Field;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields.Schema;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormGrant;
import com.forge.modules.workflow.mapper.WfFormMapper;
import com.forge.modules.workflow.mapper.WfProcessExtMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 配置单个部署的填表范围并核验申请人的建议。唯一的写入是管理员显式修改范围。 */
@Service
@RequiredArgsConstructor
public class WfFormAssistService {
    private final TenantProperties tenants;
    private final FlwProcessMapper processes;
    private final WfProcessExtMapper extensions;
    private final WfFormMapper forms;
    private final ObjectMapper mapper;
    private final WorkflowFormAgent agent;
    private final ObjectProvider<AgentRuntime> runtimes;

    /** version 随表单或授权变化。stale 表示曾经选过字段、但现已失效。 */
    public record Settings(String version, Schema schema, List<String> selected, boolean stale) {}

    /** 仅能选择本次加载的静态字段，空列表关闭。 */
    public record Update(@NotBlank String version, @NotNull @Size(max = 20) List<@NotBlank String> fields) {}

    /** 客户端仅提交已加载的表单版本和可发往模型的说明。 */
    public record Request(@NotBlank String formVersion, @NotBlank @Size(max = 2000) String text) {}

    /** 未提取的必填项交由浏览器结合现有值提示，已有表单内容无需发送给模型。 */
    public record Preview(Long runId, String version, List<Suggestion> suggestions, List<Field> missing,
                          List<String> skipped, String message) {}

    /** 仅接收申请人明确勾选的展示值，服务端按原授权和最新字段约束重新转换类型。 */
    public record Selection(@NotBlank String version,
                            @NotNull @Size(min = 1, max = 20) Map<@NotBlank String, @NotBlank @Size(max = 500) String> values) {}

    /** 查询当前已部署表单的可勾选字段，失效授权不能自动套用在新表单上。 */
    public Settings settings(long processId) {
        var current = load(processId, false, false);
        return new Settings(current.version(), current.schema(), current.keys(),
                current.keys().isEmpty() && WorkflowFormGrant.enabledVersion(current.ext()) != null);
    }

    /** 锁住同一扩展行后复核旧版本，避免两个管理员互相覆盖。只更新元数据，禁止改动流程图或审批策略。 */
    @Transactional(rollbackFor = Exception.class)
    public void configure(long processId, Update update) {
        var current = load(processId, false, true);
        requireVersion(current.version(), update.version());
        var selected = new HashSet<>(update.fields());
        if (selected.size() != update.fields().size() || selected.size() > 20
                || current.schema().fields().stream().filter(f -> selected.contains(f.key())).count() != selected.size()) {
            throw new BusinessException("请重新选择可用的流程字段");
        }
        String metadata = WorkflowFormGrant.update(current.ext(), current.formVersion(), update.fields());
        int count = extensions.update(new LambdaUpdateWrapper<WfProcessExt>()
                .eq(WfProcessExt::getId, current.ext().getId()).eq(WfProcessExt::getProcessId, processId)
                .set(WfProcessExt::getMetaInfo, metadata));
        if (count != 1) throw stale();
    }

    /** 在模型调用前后分别读取授权。只有本轮验收过的原文片段、未填项和静态控件信息可返回。 */
    public Preview suggest(long processId, Request request) {
        var runtime = runtimes.getIfAvailable();
        if (runtime == null) throw new BusinessException(503, "AI 服务未启用，请手动填写");
        var current = load(processId, true, false);
        requireVersion(current.formVersion(), request.formVersion());
        var facts = new Facts(request.text(), current.allowed());
        var outcome = runtime.runOn(agent, String.valueOf(processId), () -> {
            requireVersion(current.version(), load(processId, true, false).version());
            return facts;
        });
        requireVersion(current.version(), load(processId, true, false).version());
        if (outcome.status() != AgentOutcome.Status.SUCCEEDED || outcome.value() == null) {
            String message = outcome.failureCode() == AgentFailureCode.BUSINESS_REJECTED
                    ? "没有可核对的建议，请写明唯一的数量、具体日期或选项名称。"
                    : outcome.failureCode() == null ? "未能提取建议，请手动填写" : outcome.failureCode().message();
            return new Preview(outcome.runId(), current.version(), List.of(), List.of(), List.of(), message);
        }
        var suggestions = WorkflowFormAgent.suggestions(facts, outcome.value());
        var missing = facts.fields().stream()
                .filter(f -> suggestions.stream().noneMatch(s -> s.field().key().equals(f.key()))).toList();
        return new Preview(outcome.runId(), current.version(), suggestions, missing, current.schema().skipped(),
                suggestions.isEmpty() ? "没有可核对的建议，请补充说明或手动填写" : null);
    }

    /** 只校验并返回选定字段，既不调用模型也不写入工作流。前端仍需检查手填值有无变化。 */
    public Map<String, Object> check(long processId, Selection selection) {
        var current = load(processId, true, false);
        requireVersion(current.version(), selection.version());
        var result = new LinkedHashMap<String, Object>();
        for (var field : current.allowed()) {
            if (!selection.values().containsKey(field.key())) continue;
            Object value = field.parse(selection.values().get(field.key()));
            if (value == null) throw new BusinessException("请检查「" + field.label() + "」的格式或取值范围");
            result.put(field.key(), value);
        }
        if (result.isEmpty() || result.size() != selection.values().size()) throw stale();
        return result;
    }

    private record Snapshot(WfProcessExt ext, String formVersion, String version, Schema schema, List<String> keys) {
        List<Field> allowed() {
            return schema.fields().stream().filter(f -> keys.contains(f.key())).toList();
        }
    }

    private Snapshot load(long id, boolean forStart, boolean lock) {
        Long tenant = TenantContextHolder.getTenantId();
        if (Boolean.TRUE.equals(tenants.getEnable()) && (tenant == null || TenantContextHolder.isIgnore())) {
            throw new BusinessException(403, "请先选择业务租户");
        }
        // FlowLong 租户列为字符串。即使单租户关闭了拦截器，也只读默认租户的扩展和表单。
        long owner = Boolean.TRUE.equals(tenants.getEnable()) ? tenant : 1L;
        var process = processes.selectById(id);
        if (process == null || !String.valueOf(owner).equals(process.getTenantId())
                || !Objects.equals(FlowState.active.getValue(), process.getProcessState())) throw unavailable();
        var query = new QueryWrapper<WfProcessExt>().eq("tenant_id", owner).eq("process_id", id);
        if (lock) query.last("FOR UPDATE");
        var ext = extensions.selectOne(query);
        if (ext == null || !Integer.valueOf(10).equals(ext.getFormType()) || ext.getFormId() == null) throw unavailable();
        if (forStart) {
            WorkflowPermissionSupport.requireStartScope(process, SecurityUtils.getCurrentUserId(), () -> ext, mapper);
        }
        var form = forms.selectOne(new QueryWrapper<WfForm>().eq("tenant_id", owner).eq("id", ext.getFormId()));
        if (form == null || !Integer.valueOf(0).equals(form.getStatus())) throw unavailable();
        String formVersion = WorkflowFormFields.version(form);
        var keys = WorkflowFormGrant.allowed(ext, formVersion);
        var snapshot = new Snapshot(ext, formVersion, WorkflowFormGrant.version(ext, formVersion),
                WorkflowFormFields.read(form), keys);
        if (forStart && (keys.isEmpty() || keys.size() > 20 || snapshot.allowed().size() != keys.size())) throw stale();
        return snapshot;
    }

    private static BusinessException unavailable() {
        return new BusinessException(404, "流程或关联表单不可用");
    }

    private static BusinessException stale() {
        return new BusinessException(409, "流程表单或填表授权已变化，请重新打开发起页面");
    }

    private static void requireVersion(String expected, String actual) {
        if (!expected.equals(actual)) throw stale();
    }
}
