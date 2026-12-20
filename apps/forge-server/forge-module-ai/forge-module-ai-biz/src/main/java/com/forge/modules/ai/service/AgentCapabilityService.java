package com.forge.modules.ai.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.kernel.RunScopedCache;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolApprovals;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Risk;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Budget;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Draft;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Node;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Tool;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.TrialLimits;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.View;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** 仅解析独立 Agent。对话按当前身份筛选工具，业务入口只列代码上限，不构造业务输入或伪造资源授权。 */
@Service
@RequiredArgsConstructor
public class AgentCapabilityService {
    private final AiAgentConfigService configs;
    private final AiAgentConfigMapper agents;
    private final AiModelConfigMapper models;
    private final AiModelResolver resolver;
    private final AgentCatalog catalog;
    private final ToolRegistry tools;
    private final AgentSkillCatalog skills;
    private final TenantProperties tenants;
    private final AgentProperties properties;
    private final AiModuleConfig module;
    private final ObjectMapper json;
    private final EvaluationOverlay overlay;

    /** 仅在服务内部传递给无工具试跑，控制器只能返回 view。 */
    record Resolved(View view, AiAgentConfig config, AiModelConfig decision,
                    AgentDefinition<?, ?> definition, String skillPrompt) {}

    /** 预览当前配置或内存草稿。定时分支使用无登录用户的通用工具范围，不触发调度。 */
    public View preview(long id, Draft draft, boolean scheduled) {
        return resolve(id, draft, scheduled).view();
    }

    /** 每次试跑重新读取授权、模型、技能和定义，禁止使用客户端回传的已解析对象。 */
    Resolved resolve(long id, Draft draft, boolean scheduled) {
        // 平台管理全局配置时允许未选租户，只加载全局默认值，禁止读取租户技能和用户工具或试跑。
        var actor = UserContext.get();
        boolean globalOnly = Boolean.TRUE.equals(tenants.getEnable()) && TenantContextHolder.getTenantId() == null
                && actor != null && actor.isPlatformAdmin() && actor.getUserId() != null && actor.getUserId() > 0;
        long tenant = globalOnly ? 0L : TenantSkillScope.checkUser(tenants);
        var current = configs.getById(id);
        if (current == null) throw new BusinessException(404, "Agent 配置不存在");
        var config = current;
        if (draft != null) {
            if (!has("ai:agent:config")) throw new BusinessException(403, "无权预览全局配置变更");
            var patch = new AiAgentConfig();
            BeanUtils.copyProperties(draft, patch);
            config = configs.preview(current, patch);
        } else if (!globalOnly && !scheduled) {
            config = new AiAgentConfig();
            BeanUtils.copyProperties(current, config);
            overlay.applyTo(config);
        }
        return describe(current, config, tenant, scheduled, globalOnly);
    }

    /** 向导提供尚无主键的服务端配置。禁用租户覆盖、灰度及工具解析，避免借用其他 Agent 的授权。 */
    Resolved creation(AiAgentConfig config) {
        if (config.getId() != null || config.getCreationTemplate() == null) throw new IllegalArgumentException("无效的新建配置");
        return describe(config, config, TenantSkillScope.checkUser(tenants), false, false);
    }

    private Resolved describe(AiAgentConfig current, AiAgentConfig config, long tenant, boolean scheduled, boolean globalOnly) {
        var id = config.getId();
        boolean business = AiAgentConfig.MODE_BUSINESS.equals(config.getExecutionMode());
        if (business && scheduled) throw new BusinessException("业务 Agent 不接受通用定时入口");
        if (!business && !AiAgentConfig.MODE_LEGACY.equals(config.getExecutionMode())
                || !ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey())) {
            throw new BusinessException("该编排图未提供独立 Agent 能力预览");
        }
        var definition = business ? catalog.find(config.getAgentCode()) : null;
        var spec = definition == null ? null : definition.spec();
        boolean assistant = !business && !scheduled && ConversationalAssistantGraph.isBuiltInAssistant(config);
        var issues = new ArrayList<String>();
        boolean enabled = Integer.valueOf(1).equals(config.getStatus());
        if (globalOnly) issues.add("当前仅显示平台默认值，切换到具体租户后可核对生效范围并试跑");
        if (!enabled) issues.add("Agent 已停用");
        if (!Boolean.TRUE.equals(module.getEnabled())) issues.add("AI 模块已停用");

        var runtime = new RunScopedCache(agents, models, resolver);
        boolean fast = definition != null && definition.preferFastResponse();
        var resolved = runtime.resolveNodeModels(config, json, fast, assistant);
        var decision = resolved.models().get("decision");
        if (decision == null) issues.add("决策模型不可用，请检查模型绑定与启用状态");
        var nodes = nodes(resolved, business);
        var settings = business ? AgentBusinessSettings.from(config, json) : null;
        var sources = business ? settings.sources().stream().sorted().toList() : List.of("CONVERSATION", "SCHEDULED");
        if (spec != null) {
            if (!settings.sources().contains(spec.source())) issues.add("配置与业务定义的调用来源不一致");
            sources = List.of(spec.source());
        }
        var active = business || globalOnly || id == null ? null : conversationTools(id, assistant, scheduled,
                !scheduled && ConversationalAssistantGraph.GRAPH_KEY.equals(config.getGraphKey()));
        int documentCount = active == null ? 0 : active.documentCount();
        var allowed = business && !globalOnly ? tools.tenantCodes(tenant, id) : null;
        List<Tool> available = business ? candidates(spec, settings).stream()
                .filter(tool -> allowed == null || allowed.contains(tool.code())).toList()
                : active == null ? List.of() : active.availableTools(null).stream().map(tool -> {
                    String mode = active.approvalMode(tool);
                    return new Tool(tool.name(), tool.definition().title(), !ToolApprovals.NONE.equals(mode),
                            tool.definition().risk(), mode);
                }).toList();
        var budget = budget(config, spec, business);
        // 新建预览仍展示正式模型的原始绑定。仅在向导试跑时使用低推理强度，避免推理占满短样例的输出额度。
        TrialLimits trialLimits = null;
        String stamp = decisionStamp(decision);
        if (id == null && decision != null) {
            var fastModel = resolver.forFastResponse(decision);
            boolean low = "low".equals(fastModel.getReasoningEffort());
            if (low) decision = fastModel;
            int seconds = Math.min(20, budget.timeoutSeconds());
            // 预览向上取整到秒，实际请求仍由客户端执行更精确的毫秒级决策超时。
            Integer clientMillis = module.getClient().getDecisionTimeout();
            if (clientMillis != null) seconds = Math.min(seconds, Math.max(1, Math.ceilDiv(clientMillis, 1000)));
            int tokens = Math.min(1024, resolver.outputTokenLimit(decision));
            trialLimits = new TrialLimits(seconds, tokens, low);
            // 将试跑策略也纳入指纹，防止跨版本节点使用不同的调用上限。
            stamp += json.writeValueAsString(trialLimits);
        }
        var ceiling = spec == null ? new Budget(business ? null : 50, null, null)
                : new Budget(spec.maxSteps(), spec.toolsPerStep(), spec.timeoutSeconds());
        var phases = phases(definition, config, decision);
        var selection = selection(config, globalOnly || id == null, issues);
        boolean visible = selection.inherited() ? !AgentSkillCatalog.hasPlatformBinding(config)
                || has("ai:skill:query") && (!Boolean.TRUE.equals(tenants.getEnable()) || UserContext.get().isPlatformAdmin())
                : has("ai:tenant-skill:query") && has("ai:tenant-skill:bind");
        if (!visible && !selection.versions().isEmpty()) issues.add("无权查看生效技能，不能携带这些技能试跑");
        var changes = AgentCapabilityDiff.between(current, config, json);
        var revision = configs.revision(current);
        // 绑定身份与候选内容，防止跨租户重放，或模型、授权及阶段发生变化后沿用旧确认。
        var fingerprint = DigestUtil.sha256Hex(json.writeValueAsString(List.of(tenant, UserContext.getCurrentUserId(),
                revision, configs.revision(config), scheduled, nodes, budget, phases, sources, available, documentCount,
                selection.inherited(), selection.versions(), visible, issues, stamp,
                definition == null ? "" : DigestUtil.sha256Hex(definition.requiredInstructions()
                        + json.writeValueAsString(definition.phases())))));
        var view = new View(revision, fingerprint, config.getAgentName(), enabled, business,
                definition instanceof ApprovedAgent<?, ?, ?>, globalOnly, scheduled, sources, spec == null ? null : spec.resourceType(),
                nodes, budget, ceiling, phases, available, documentCount, selection.inherited(), visible, selection.versions().size(),
                visible ? selection.versions() : List.of(), changes, List.copyOf(issues), trialLimits);
        return new Resolved(view, config, decision, definition, selection.prompt());
    }

    /** 同一模型编号也可切换供应商、服务地址或参数。只将这些值的摘要用于防止旧预览误调用。 */
    private String decisionStamp(AiModelConfig model) {
        if (model == null) return "";
        return DigestUtil.sha256Hex(json.writeValueAsString(Arrays.asList(model.getModelCode(), model.getProvider(),
                model.getApiEndpoint(), model.getThinkingDisabled(), model.getReasoningEffort(), model.getTemperature(), model.getUpdateTime())));
    }

    private boolean has(String permission) {
        var auth = SecurityHelper.getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> permission.equals(a.getAuthority()));
    }

    private AgentSkillCatalog.Preview selection(AiAgentConfig config, boolean globalOnly, List<String> issues) {
        try {
            return skills.preview(config, globalOnly);
        } catch (BusinessException invalid) {
            // 失效引用不能降级到同名技能或全局配置，也不在未授权的响应中暴露其编码。
            issues.add("技能已失效或授权不足，请先检查绑定");
            return new AgentSkillCatalog.Preview(false, List.of(), "");
        }
    }

    private Budget budget(AiAgentConfig config, AgentDefinition.Spec spec, boolean business) {
        if (business) {
            var effective = AgentBusinessSettings.budget(config, spec, null);
            return new Budget(effective.steps(), effective.toolsPerStep(), effective.seconds());
        }
        int seconds = Objects.requireNonNullElse(config.getTimeoutSeconds(), properties.getRunTimeoutSeconds());
        return new Budget(Objects.requireNonNullElse(config.getMaxSteps(), 8), null, Math.max(1, seconds));
    }

    private List<AgentCapabilityDtos.Phase> phases(AgentDefinition<?, ?> definition, AiAgentConfig config, AiModelConfig model) {
        if (definition == null) return List.of();
        return definition.phases().stream().map(phase -> {
            var limit = AgentBusinessSettings.budget(config, definition.spec(), phase);
            var scoped = model == null || phase.maxOutputTokens() == null ? model
                    : resolver.withOutputTokenLimit(model, phase.maxOutputTokens());
            return new AgentCapabilityDtos.Phase(phase.code(), phase.name(), limit.seconds(),
                    scoped == null ? null : resolver.outputTokenLimit(scoped), phase.protocol().name());
        }).toList();
    }

    private List<Node> nodes(RunScopedCache.NodeModels resolved, boolean business) {
        var result = new ArrayList<Node>();
        for (String key : business ? List.of("decision") : List.of("decision", "summary", "multimodal")) {
            var model = resolved.models().get(key);
            String via = resolved.bindings().get(key);
            // 内置助手的原始决策模型继承已在缓存中处理。其余总结降级与图内 summary 节点一致。
            if ("summary".equals(key) && model == null) {
                model = resolved.models().get("decision");
                via = "DECISION";
            }
            boolean quick = resolved.fastNodes().contains(key);
            result.add(model == null ? new Node(key, "UNAVAILABLE", null, null, null, null, false)
                    : new Node(key, via, model.getId(), model.getModelName(), model.getModelType(),
                    resolver.outputTokenLimit(model), quick));
        }
        return List.copyOf(result);
    }

    private ToolRegistry conversationTools(long id, boolean assistant, boolean scheduled, boolean interactive) {
        var scope = ToolExecutionContext.of(scheduled ? 0L : UserContext.getCurrentUserId(), TenantContextHolder.getTenantId());
        var active = interactive ? tools.interactiveRun(scope, assistant) : tools.legacyRun(scope);
        return active.forAgent(id, null, scope);
    }

    private List<Tool> candidates(AgentDefinition.Spec spec, AgentBusinessSettings settings) {
        if (spec == null) return settings.tools().stream().sorted().map(code -> new Tool(code, code, false, Risk.RESTRICTED)).toList();
        return spec.tools().stream().sorted(Comparator.comparing(t -> t.code()))
                .map(tool -> new Tool(tool.code(), tool.title(), tool.requiresApproval(), tool.risk())).toList();
    }
}
