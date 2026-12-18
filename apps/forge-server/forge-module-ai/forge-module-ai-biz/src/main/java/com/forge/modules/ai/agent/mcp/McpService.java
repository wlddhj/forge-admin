package com.forge.modules.ai.agent.mcp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.ai.api.agent.ScopedReadTool;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
import com.forge.modules.ai.dto.agent.McpDtos.Option;
import com.forge.modules.ai.dto.agent.McpDtos.Profile;
import com.forge.modules.ai.dto.agent.McpDtos.Receipt;
import com.forge.modules.ai.dto.agent.McpDtos.Setting;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiMcpMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 租户回执工具。登记不能扩大 Agent 或业务资源权限，所有外部通信由单次读工具发起。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class McpService {
    private static final int PER_MINUTE = 6;
    private static final String TOOL = McpReceiptSource.TOOL.code();
    private final TenantProperties tenants;
    private final McpProperties properties;
    private final AiMcpMapper mapper;
    private final AiAgentConfigMapper agents;
    private final AgentCatalog catalog;
    private final ToolRegistry registry;
    private final ObjectProvider<McpReceiptSource> sources;
    private final McpClient client;
    private final ObjectMapper json;

    /** 读取当前租户的登记、有效性以及最近二十条最小审计。不会探测外部服务。 */
    public Profile profile() {
        long tenant = tenant("ai:mcp:query");
        var row = current(tenant);
        var options = properties.approved(tenant).stream().map(s -> new Option(s.code(), s.name(),
                s.callbackId().toString(), properties.token(s) != null)).toList();
        Server service = bound(tenant, row);
        boolean granted = agentId(tenant) != null;
        return new Profile(properties.isEnabled(), row.serviceCode(), row.revision(),
                service != null && properties.token(service) != null && granted, granted, options, mapper.recent(tenant),
                PER_MINUTE, McpTransport.TIMEOUT_SECONDS, McpTransport.MAX_BYTES);
    }

    /** 只从当前登记列表选择。停用不依赖凭据、服务地址或工具授权仍有效。 */
    @Transactional(rollbackFor = Exception.class)
    public void change(Change change) {
        long tenant = tenant("ai:mcp:query", "ai:mcp:manage");
        long user = UserContext.getCurrentUserId();
        String code = change.serviceCode();
        String hash = null;
        if (code != null) {
            var service = properties.approved(tenant).stream().filter(s -> code.equals(s.code())).findFirst()
                    .orElseThrow(() -> new BusinessException(403, "该服务未在当前租户登记"));
            if (properties.token(service) == null) throw new BusinessException("服务凭据尚未就绪");
            if (agentId(tenant) == null) throw new BusinessException("请先检查流程异常排查 Agent 及其租户工具授权");
            hash = service.fingerprint();
        }
        int changed = change.revision() == 0 ? mapper.insertSetting(tenant, user, code, hash)
                : mapper.updateSetting(tenant, user, code, hash, change.revision());
        if (changed != 1) throw new BusinessException(409, "接入设置已变化，请刷新后再试");
    }

    /** 调用前单独落审计和配额，避免网络等待占用事务，失败不回滚调用记录。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Receipt receipt(long instance, long record) {
        long tenant = tenant("ai:mcp:use", "workflow:instance:query", "workflow:callback:query");
        long user = UserContext.getCurrentUserId();
        if (instance < 1 || record < 1) throw new BusinessException(400, "流程实例或投递编号无效");
        var setting = current(tenant);
        String key = UUID.randomUUID().toString();
        long start = System.nanoTime();
        if (mapper.beginCall(tenant, user, key, TOOL, setting.serviceCode()) != 1) throw auditError();
        String result = Reason.UNAVAILABLE.name();
        try {
            Receipt receipt = execute(tenant, user, instance, record, setting);
            result = receipt.available() ? "SUCCESS" : "NOT_FOUND";
            return receipt;
        } catch (McpFailure failure) {
            result = failure.reason.name();
            return missing(failure.reason);
        } catch (BusinessException denied) {
            result = Reason.DENIED.name();
            return missing(Reason.DENIED);
        } catch (RuntimeException failure) {
            log.warn("MCP 回执查询未完成 requestKey={} type={}", key, failure.getClass().getSimpleName());
            return missing(Reason.UNAVAILABLE);
        } finally {
            int elapsed = (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
            if (mapper.finishCall(tenant, key, result, elapsed) != 1) throw auditError();
        }
    }

    private Receipt execute(long tenant, long user, long instance, long record, Setting setting) {
        var server = bound(tenant, setting);
        if (server == null) throw new McpFailure(Reason.DISABLED);
        Long agent = agentId(tenant);
        if (agent == null) throw new McpFailure(Reason.DENIED);
        var source = sources.getObject();
        String digest = source.authorize(tenant, server.callbackId(), instance, record);
        String token = properties.token(server);
        if (token == null) throw new McpFailure(Reason.CREDENTIAL);
        if (mapper.acquire(tenant, setting.revision(), PER_MINUTE) != 1) {
            throw new McpFailure(setting.equals(current(tenant)) ? Reason.LIMITED : Reason.DISABLED);
        }
        Runnable recheck = () -> {
            if (!setting.equals(current(tenant)) || !server.equals(bound(tenant, setting))) {
                throw new McpFailure(Reason.DISABLED);
            }
            if (!token.equals(properties.token(server))) throw new McpFailure(Reason.CREDENTIAL);
            if (tenant != tenant("ai:mcp:use") || user != UserContext.getCurrentUserId()
                    || !agent.equals(agentId(tenant))
                    || !digest.equals(source.authorize(tenant, server.callbackId(), instance, record))) {
                throw new McpFailure(Reason.DENIED);
            }
        };
        var scope = new ToolExecutionContext(user, tenant, McpReceiptSource.SOURCE, "workflow-instance",
                Long.toString(instance));
        var lookup = new ScopedReadTool(McpReceiptSource.TOOL, scope, () ->
                new AgentToolOutput(Map.of(), client.lookup(server, token, digest, recheck), "已查询接收方回执"));
        var tools = registry.businessRun(List.of(lookup)).forAgent(agent, null, scope);
        var output = (AgentToolOutput) tools.execute(TOOL, Map.of(), scope);
        // 调用途中停用、撤权或出现新投递时，丢弃已返回的旧回执。
        recheck.run();
        return (Receipt) output.value();
    }

    /** 同时核验代码声明、启用的业务配置、调用来源与 2B 租户工具上限，执行时仍由工具注册表复核。 */
    private Long agentId(long tenant) {
        var definition = catalog.find(McpReceiptSource.AGENT_CODE);
        if (sources.getIfAvailable() == null || definition == null || !definition.spec().tools().contains(McpReceiptSource.TOOL)) {
            return null;
        }
        var config = agents.selectOne(new LambdaQueryWrapper<AiAgentConfig>()
                .select(AiAgentConfig::getId, AiAgentConfig::getGraphKey, AiAgentConfig::getExecutionMode,
                        AiAgentConfig::getAllowedSources, AiAgentConfig::getAllowedTools, AiAgentConfig::getMaxSteps,
                        AiAgentConfig::getToolsPerStep, AiAgentConfig::getTimeoutSeconds)
                .eq(AiAgentConfig::getAgentCode, McpReceiptSource.AGENT_CODE).eq(AiAgentConfig::getStatus, 1));
        if (config == null) return null;
        try {
            var settings = AgentBusinessSettings.from(config, json);
            var allowed = registry.tenantCodes(tenant, config.getId());
            return settings.sources().contains(McpReceiptSource.SOURCE) && settings.tools().contains(TOOL)
                    && (allowed == null || allowed.contains(TOOL)) ? config.getId() : null;
        } catch (BusinessException | JacksonException invalid) {
            return null;
        }
    }

    private long tenant(String... required) {
        if (!AssistantAccess.has(required)) throw new BusinessException(403, "无权操作当前租户的 MCP 工具");
        return TenantSkillScope.checkUser(tenants);
    }

    private Setting current(long tenant) {
        return Objects.requireNonNullElse(mapper.setting(tenant), new Setting(null, null, 0));
    }

    private Server bound(long tenant, Setting row) {
        return properties.approved(tenant).stream().filter(s -> s.code().equals(row.serviceCode())
                && s.fingerprint().equals(row.bindingHash())).findFirst().orElse(null);
    }

    private static Receipt missing(Reason reason) {
        return new Receipt(false, "未取得接收方回执。" + reason.message + "。本地投递结果不变。");
    }

    private static BusinessException auditError() {
        return new BusinessException("回执查询审计不可用，未取得可展示的回执");
    }
}
