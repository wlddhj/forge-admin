package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRunEvent;
import com.forge.modules.ai.api.agent.AgentRunRequest;
import com.forge.modules.ai.api.agent.AgentRunResult;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 解析全局配置和本次工具授权，将业务运行交给通用编排图。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AgentRuntimeImpl implements AgentRuntime {

    private final AiAgentConfigMapper configMapper;
    private final AgentGraphRunner runner;
    private final TenantProperties tenantProperties;
    private final ObjectMapper objectMapper;
    private final AgentCatalog catalog;
    private final AgentOperationService operations;
    private final EvaluationOverlay overlay;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public <I, R> AgentOutcome<R> runOn(AgentDefinition<I, R> definition, String resourceId,
                                        Supplier<? extends I> authorizeAndLoad) {
        var scope = definition.spec().scope(UserContext.getCurrentUserId(), TenantContextHolder.getTenantId(), resourceId);
        return runDefined(definition, scope, authorizeAndLoad);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public <I, R> AgentOutcome<R> run(AgentDefinition<I, R> definition, ToolExecutionContext scope, I input) {
        return runDefined(definition, scope, () -> input);
    }

    private <I, R> AgentOutcome<R> runDefined(AgentDefinition<I, R> definition, ToolExecutionContext scope,
                                               Supplier<? extends I> authorizeAndLoad) {
        requireTrustedScope(scope);
        var spec = definition.spec();
        if (catalog.find(spec.code()) != definition || !spec.source().equals(scope.source())
                || !spec.resourceType().equals(scope.resourceType())) {
            throw new BusinessException(403, "业务 Agent 与调用范围不匹配");
        }
        if (definition instanceof ApprovedAgent<?, ?, ?> && scope.resourceId().length() > 128) {
            throw new BusinessException("业务资源标识超过 128 字符");
        }
        var config = enabledConfig(spec.code());
        var observation = overlay.applyTo(config);
        I input = authorizeAndLoad.get();
        var prepared = definition.prepare(input, scope);
        if (prepared.tools().stream().anyMatch(t -> !spec.tools().contains(t.definition()))) {
            throw new BusinessException("工具未在业务 Agent 中声明");
        }
        var request = new AgentRunRequest(spec.code(), prepared.prompt(), scope, prepared.tools(), prepared.jsonObjectOutput());
        validateInputAndTools(request);
        // 必须遵守的代码指令和管理员指导分别版本化，业务事实仅进入本次模型输入。
        var phase = prepared.phase();
        String required = definition.requiredInstructions().strip() + "\n" + phase.instructions().strip()
                + "\n最终答案文本只输出符合以下 JSON Schema 的 JSON，不附 Markdown 代码围栏或解释：\n"
                + AgentJson.resultSchema(definition.resultType());
        String admin = Objects.toString(config.getSystemPrompt(), "");
        config.setSystemPrompt("管理员任务指导：\n" + admin + "\n\n下列业务规则和输出约束优先：\n" + required);
        var budget = AgentBusinessSettings.budget(config, spec, phase);
        config.setMaxSteps(budget.steps());
        config.setToolsPerStep(budget.toolsPerStep());
        config.setTimeoutSeconds(budget.seconds());
        var profile = BusinessRunProfile.of(phase, required, admin, config.getUserPromptTemplate(),
                config.getTimeoutSeconds(), observation);
        var value = new AtomicReference<R>();
        var result = runner.runBusiness(config, request, null, definition.preferFastResponse(), profile,
                definition.guard(input), (run, answer, observations) -> {
            R decoded;
            try {
                decoded = Objects.requireNonNull(AgentJson.readResult(answer, definition.resultType()));
            } catch (RuntimeException invalid) {
                // 异常原文可能包含合同等业务内容，只记录结构元数据。
                log.warn("Agent 结果校验失败 runId={} agentCode={} resultType={} errorType={} details={}", run.getId(),
                        spec.code(), definition.resultType().getSimpleName(), invalid.getClass().getSimpleName(),
                        AgentJson.mismatchDetails(invalid, definition.resultType()));
                run.setFailureCode(AgentFailureCode.INVALID_FORMAT.name());
                run.setErrorMsg(AgentFailureCode.INVALID_FORMAT.message());
                return AiAgentRun.STATUS_INVALID_OUTPUT;
            }
            var completion = definition.verifyResult(input, decoded, observations);
            if (!completion.accepted()) {
                run.setFailureCode(AgentFailureCode.BUSINESS_REJECTED.name());
                run.setErrorMsg(Objects.requireNonNullElse(completion.summary(), AgentFailureCode.BUSINESS_REJECTED.message()));
                log.warn("Agent 结果未通过业务验收 runId={} agentCode={} reason={}", run.getId(), spec.code(), run.getErrorMsg());
                return AiAgentRun.STATUS_INVALID_OUTPUT;
            }
            // 审批待办提交后才发布待审批结果。空提议表示业务已确认无需变更。
            if (definition instanceof ApprovedAgent<I, R, ?> writer) {
                if (operations.propose(run, scope, writer, input, decoded)) {
                    value.set(decoded);
                    return AiAgentRun.STATUS_WAITING_APPROVAL;
                }
                run.setFinalAnswer("业务已确认无需变更");
            } else {
                run.setFinalAnswer(completion.summary());
            }
            value.set(decoded);
            return AiAgentRun.STATUS_SUCCEEDED;
        });
        var status = AgentOutcome.Status.valueOf(result.status());
        R verified = status == AgentOutcome.Status.SUCCEEDED || status == AgentOutcome.Status.WAITING_APPROVAL ? value.get() : null;
        return new AgentOutcome<>(result.runId(), status, verified, result.observations(), result.failureReason(), result.failureCode());
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AgentRunResult run(AgentRunRequest request, Consumer<AgentRunEvent> observer) {
        ToolExecutionContext scope = request.scope();
        requireTrustedScope(scope);
        if (catalog.find(request.agentCode()) != null) {
            throw new BusinessException(403, "已注册的 Agent 需通过其定义调用");
        }
        var config = enabledConfig(request.agentCode());
        return runner.runBusiness(config, effectiveRequest(request, config), observer);
    }

    private AiAgentConfig enabledConfig(String code) {
        AiAgentConfig config = configMapper.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                .eq(AiAgentConfig::getAgentCode, code));
        if (config == null || !AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode())) {
            throw new BusinessException(403, "当前入口无法运行该 Agent");
        }
        if (!Integer.valueOf(1).equals(config.getStatus())) {
            throw new BusinessException(403, "Agent 已停用");
        }
        // 同一事务的 MyBatis 一级缓存可能复用实体，试点只能作用于请求副本。
        var scoped = new AiAgentConfig();
        org.springframework.beans.BeanUtils.copyProperties(config, scoped);
        return scoped;
    }

    private AgentRunRequest effectiveRequest(AgentRunRequest request, AiAgentConfig config) {
        validateInputAndTools(request);
        ToolExecutionContext scope = request.scope();
        AgentBusinessSettings settings = AgentBusinessSettings.from(config, objectMapper);
        if (scope.source() == null || !settings.sources().contains(scope.source())) {
            throw new BusinessException(403, "当前入口无法运行该 Agent");
        }
        var effectiveTools = request.tools().stream().filter(tool -> settings.tools().contains(tool.name())).toList();
        return new AgentRunRequest(request.agentCode(), request.input(), scope, effectiveTools);
    }

    /** 校验来源绑定的调用人和租户，业务资源的授权由业务调用方先完成。 */
    private void requireTrustedScope(ToolExecutionContext scope) {
        if (scope == null || !scope.hasUser() || !Objects.equals(scope.userId(), UserContext.getCurrentUserId())
                || scope.resourceType() == null || scope.resourceType().isBlank()
                || scope.resourceId() == null || scope.resourceId().isBlank()) {
            throw new BusinessException(403, "缺少已授权的 Agent 业务范围");
        }
        if (Boolean.TRUE.equals(tenantProperties.getEnable())
                && (scope.tenantId() == null || TenantContextHolder.isIgnore()
                || !Objects.equals(scope.tenantId(), TenantContextHolder.getTenantId()))) {
            throw new BusinessException(403, "缺少有效的 Agent 租户范围");
        }
    }

    /** 业务入口只执行只读工具，拒绝重复编码以免工具实现相互覆盖。 */
    private void validateInputAndTools(AgentRunRequest request) {
        if (request.input() == null || request.input().isBlank()) {
            throw new BusinessException("Agent 输入不能为空");
        }
        var names = new HashSet<String>();
        for (AgentTool tool : request.tools()) {
            if (tool.effect() != Effect.READ || tool.highRisk() || tool.name() == null || tool.name().isBlank() || !names.add(tool.name())) {
                throw new BusinessException(403, "工具超出业务 Agent 的授权范围");
            }
        }
    }

}
