package com.forge.modules.ai.agent.bot;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.BotIdentityService;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.ApprovedAgent;
import com.forge.modules.ai.api.agent.BotTemplate;
import com.forge.modules.ai.api.agent.LocalBotTemplate;
import com.forge.modules.ai.api.agent.McpBotTemplate;
import com.forge.modules.ai.dto.agent.BotDtos.Template;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 从业务 Agent 的唯一目录自动注册岗位。只接受明确的只读策略，声明冲突在启动时拒绝，禁止按编码兜底。 */
@Component
public final class BotTemplateRegistry {
    private final Map<String, BotExecutor<?, ?>> executors;

    /** 只绑定静态声明和依赖，不在启动时恢复任何用户身份或访问租户的外部资源。 */
    public BotTemplateRegistry(AgentCatalog catalog, AgentAccessPolicy policy,
                               BotIdentityService identities, BotMcpGateway gateway) {
        var entries = new ArrayList<BotExecutor<?, ?>>();
        for (var bean : catalog.definitions()) {
            if (!(bean instanceof BotTemplate<?, ?> template)) continue;
            var spec = template.spec();
            if (bean instanceof ApprovedAgent<?, ?, ?> || !"bot-execution".equals(spec.resourceType())) {
                throw new IllegalArgumentException("岗位模板必须是只读的巡检运行 " + spec.code());
            }
            if (template instanceof LocalBotTemplate<?> local && spec.tools().size() == 1
                    && local.sourceTool() != null && local.sourceTool().effect() == Effect.READ
                    && !local.sourceTool().highRisk()) {
                entries.add(new LocalBotExecutor<>(local, policy));
            } else if (template instanceof McpBotTemplate<?> mcp && spec.tools().isEmpty()
                    && mcp.sourceName() != null && !mcp.sourceName().isBlank()
                    && BotIdentityService.supports(mcp.supportedTools())) {
                entries.add(new McpBotExecutor<>(mcp, identities, gateway));
            } else {
                throw new IllegalArgumentException("岗位模板来源或工具声明不合法 " + spec.code());
            }
        }
        executors = entries.stream().collect(Collectors.toUnmodifiableMap(e -> e.template().spec().code(), Function.identity()));
    }

    BotExecutor<?, ?> find(String code) { return code == null ? null : executors.get(code); }

    BotExecutor<?, ?> require(String code) {
        var executor = find(code);
        if (executor == null) throw new BusinessException(403, "当前岗位模板不可用");
        return executor;
    }

    /** 保持本地岗位优先的稳定顺序，未取得服务身份管理资格时不暴露对应模板入口。 */
    List<Template> visible() {
        return executors.values().stream().filter(BotExecutor::visible).map(executor -> {
            var spec = executor.template().spec();
            return new Template(spec.code(), spec.name(), spec.prompt(), executor.sourceName(),
                    spec.timeoutSeconds(), executor.capabilities(), executor.supportedTools());
        }).sorted(Comparator.comparing((Template t) -> t.capabilities().serviceIdentity())
                .thenComparing(Template::code)).toList();
    }

    /** 汇报必须显式声明，服务身份策略在本阶段没有对外投递能力。 */
    LocalBotTemplate<?> report(String code) {
        if (require(code).template() instanceof LocalBotTemplate<?> local && local.report() != null) return local;
        throw new BusinessException(403, "当前岗位不支持汇报");
    }

    List<String> reportCodes() {
        return executors.entrySet().stream().filter(e -> e.getValue().capabilities().reportable())
                .map(Map.Entry::getKey).toList();
    }
}
