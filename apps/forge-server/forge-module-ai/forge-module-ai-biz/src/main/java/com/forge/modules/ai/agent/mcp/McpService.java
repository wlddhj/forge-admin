package com.forge.modules.ai.agent.mcp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.kernel.AgentBusinessSettings;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.ToolApprovals;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.ai.api.agent.ScopedReadTool;
import com.forge.modules.ai.dto.agent.McpCallDtos.Origin;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Grant;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Outcome;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Trial;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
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
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 租户 MCP 连接测试、汇总、流程回执、试查与对话调用。真实请求共享限流和审计，演示不接触真实资源。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class McpService {
    static final int PER_MINUTE = 6;
    private static final String TOOL = McpReceiptSource.TOOL.code();
    private static final String AGENT_CALL = "MCP_AGENT";
    private final TenantProperties tenants;
    private final McpProperties properties;
    private final AiMcpMapper mapper;
    private final AiAgentConfigMapper agents;
    private final AgentCatalog catalog;
    private final ToolRegistry registry;
    private final ObjectProvider<McpReceiptSource> sources;
    private final McpClient client;
    private final ObjectMapper json;
    private final McpDirectory directory;

    /** 读取当前租户的登记、有效性以及最近二十条最小审计。不会探测外部服务。 */
    public Profile profile() {
        long tenant = tenant("ai:mcp:query");
        var row = current(tenant);
        var options = directory.options(tenant);
        var target = directory.bound(tenant, row);
        boolean granted = agentId(tenant) != null;
        return new Profile(properties.isEnabled() || !options.isEmpty(), row.serviceCode(), row.revision(),
                target != null && granted && ready(target), granted, options, mapper.recent(tenant),
                PER_MINUTE, target == null ? McpProperties.DEFAULT_TIMEOUT_SECONDS : target.server().effectiveTimeoutSeconds(),
                McpTransport.MAX_BYTES);
    }

    private boolean ready(McpDirectory.Target target) {
        try {
            return directory.credential(target) != null;
        } catch (McpFailure invalid) {
            return false;
        }
    }

    /** 只从当前登记列表选择。停用不依赖凭据、服务地址或工具授权仍有效。 */
    @Transactional(rollbackFor = Exception.class)
    public void change(Change change) {
        long tenant = tenant("ai:mcp:query", "ai:mcp:manage");
        long user = UserContext.getCurrentUserId();
        String code = change.serviceCode();
        String hash = null;
        if (code != null) {
            var target = directory.select(tenant, change);
            if (!ready(target)) throw new BusinessException("服务凭据尚未就绪");
            if (agentId(tenant) == null) throw new BusinessException("请先检查流程异常排查 Agent 及其租户工具授权");
            hash = McpDirectory.fingerprint(target);
        }
        // 只有尚无设置行时才按版本零新增。在线服务已创建的共享限流窗口始终使用原行版本。
        int changed = change.revision() == 0
                ? mapper.insertSetting(tenant, user, code, hash)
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
        var outcome = audit(tenant, TOOL, setting.serviceCode(), () -> {
            var result = execute(tenant, user, instance, record, setting);
            return new Outcome(result.available(), result.message());
        });
        return new Receipt(outcome.success(), outcome.message());
    }

    /** 只握手与发现。校验版本后才用独立的本地事务保存完整快照。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome probe(long id, int revision) {
        long tenant = directory.tenant("ai:mcp:register");
        var row = directory.require(tenant, id, revision);
        return audit(tenant, "MCP_DISCOVERY", row.code(), () -> {
            String token = acquire(tenant, row);
            var list = client.probe(McpDirectory.server(tenant, row), token);
            McpTrace.enter(Phase.SAVE);
            directory.discovered(tenant, row, list);
            long allowed = list.stream().filter(Tool::allowed).count();
            return new Outcome(true, "连接成功，发现 " + list.size() + " 个工具，其中 " + allowed + " 个可授权。");
        });
    }

    /** 只有授权人能申请公开仓库免审批。先在事务外核验，失败不改变原授权，关闭和撤权无需联网。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void grant(long id, Grant input) {
        long tenant = directory.tenant("ai:mcp:manage");
        var checked = directory.validateGrant(tenant, id, input);
        Long repositoryId = checked.retainedRepositoryId();
        if (Boolean.TRUE.equals(input.publicRead()) && repositoryId == null) {
            if (mapper.acquire(tenant, null, PER_MINUTE) != 1) throw new BusinessException("核验过于频繁，请稍后重试");
            try {
                var adapter = McpAdapters.resolve(checked.row().endpoint());
                // 只在本次明确申请时读取同租户、同版本的加密凭据。仅认证方式变动不影响已有工具绑定。
                String token = checked.authenticatedVerification() ? directory.token(tenant, checked.row()) : null;
                repositoryId = verifyRepository(adapter, input.repository(), null, token, Long.MAX_VALUE);
            } catch (McpFailure unavailable) {
                throw new BusinessException(unavailable.verificationMessage());
            }
        }
        directory.grant(tenant, checked, input, repositoryId);
    }

    /** 无参的租户汇总独立授权，前后两次读取同一行版本，拒绝在途撤权或删除。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome report(long id, int revision, String name) {
        long tenant = directory.tenant("ai:mcp:report");
        long user = UserContext.getCurrentUserId();
        var row = directory.require(tenant, id, revision);
        if (!McpTools.report(name)) throw new BusinessException(400, "不支持该汇总工具");
        return audit(tenant, name, row.code(), () -> {
            Tool tool = McpDirectory.authorized(row, name);
            if (tool == null) throw new McpFailure(Reason.DENIED);
            String token = acquire(tenant, row);
            Runnable check = () -> {
                if (directory.tenant("ai:mcp:report") != tenant || user != UserContext.getCurrentUserId()
                        || !directory.usable(tenant, row) || !row.equals(directory.require(tenant, id, revision))) {
                    throw new McpFailure(Reason.DENIED);
                }
            };
            String result = client.report(McpDirectory.server(tenant, row), token, tool, check);
            McpTrace.enter(Phase.RECHECK);
            check.run();
            McpFailure.require(result != null && !result.isBlank());
            return new Outcome(true, result);
        });
    }

    /** 试查和对话执行分权。试查不能选择服务地址、身份、模型或任意远端工具。 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome trial(long id, Trial trial) {
        long tenant = directory.tenant("ai:mcp:debug");
        var row = directory.require(tenant, id, trial.revision());
        var tool = McpDirectory.authorized(row, trial.name());
        if (tool == null || tool.form() == null) throw new BusinessException(403, "请先授权此只读工具");
        return dynamic(tenant, row, tool, trial.arguments(), "MCP_TRIAL", null, () -> directory.tenant("ai:mcp:debug"), null);
    }

    /**
     * 仅由单次运行绑定的工具调用。注册表按原始调用人复核权限，不能借管理员的调试权限执行。
     * 在途授权检查失败时丢弃外部结果并抛出 403，让工具步骤与 MCP 审计保留相同的拒绝原因。
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Outcome runTool(Row snapshot, Tool tool, Map<String, Object> args, Origin origin, Runnable recheck,
                           Consumer<Phase> progress) {
        long tenant = tenant("ai:agent:run", "ai:mcp:invoke");
        return dynamic(tenant, snapshot, tool, args, AGENT_CALL, origin, recheck, progress);
    }

    private Outcome dynamic(long tenant, Row row, Tool tool, Map<String, Object> args, String purpose,
                            Origin origin, Runnable recheck, Consumer<Phase> progress) {
        var adapter = McpAdapters.resolve(row.endpoint());
        var checked = McpArguments.validate(adapter, tool, args);
        long user = UserContext.getCurrentUserId();
        boolean publicRead = origin != null && ToolApprovals.NONE.equals(origin.approvalMode());
        return audit(tenant, purpose, row.code(), tool.name(), origin, () -> {
            McpTrace.observe(progress);
            McpTrace.bind(tool.form().agentCode());
            // 发现前、发送业务参数前、接收结果后分别重新读取，拒绝在途撤权、改址、换仓和跨身份结果。
            Runnable guard = () -> {
                verify(tenant, row, tool);
                if (user != UserContext.getCurrentUserId()) throw new McpFailure(Reason.DENIED);
                recheck.run();
            };
            return invoke(tenant, row, tool, checked, publicRead, guard, () -> acquire(tenant, row));
        });
    }

    /** BOT 准入已同事务登记审计与租户限流。只允许公开仓库双核验，绝不借用个人审批或重复扣减配额。 */
    Outcome botQuery(BotIdentityService.Permit permit, Runnable guard, Consumer<String> collect) {
        var row = permit.service();
        var tool = permit.tool();
        try (var trace = new McpTrace()) {
            return audited(permit.tenant(), permit.key(), "MCP_BOT", null, () -> {
                McpTrace.bind(tool.form().agentCode());
                var checked = McpArguments.validate(McpAdapters.resolve(row.endpoint()), tool, Map.of("perPage", 1));
                var response = invoke(permit.tenant(), row, tool, checked, true, guard, () -> directory.token(permit.tenant(), row));
                // 在审计内完成结构校验，损坏或截断的响应不能记为成功。手动验证不提取业务数据。
                if (collect != null) collect.accept(response.message());
                // 验证只报告授权可用性，不把外部正文带回管理端或交给模型。
                return new Outcome(true, "只读验证成功，已计入今日额度");
            }, trace, collect != null);
        }
    }

    /** 调用者各自提供身份复核与取凭据逻辑。公共路径统一处理发现、服务时限及业务请求前后两次仓库核验。 */
    private Outcome invoke(long tenant, Row row, Tool tool, Map<String, Object> checked, boolean publicRead,
                           Runnable guard, Supplier<String> credential) {
        var adapter = McpAdapters.resolve(row.endpoint());
        guard.run();
        var server = McpDirectory.server(tenant, row);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(server.effectiveTimeoutSeconds());
        String token = credential.get();
        // MCP 握手和发现不含业务参数。只在真实发送前与接收后按授权快照核验，避免列表浏览触发外呼。
        // 使用同一套校验逻辑，明确区分发出业务请求前和收到结果后，不能根据最终状态倒推。
        Consumer<Boolean> dispatch = after -> {
            McpTrace.enter(after ? Phase.RECHECK : Phase.CHECK);
            guard.run();
            if (!publicRead) return;
            if (!adapter.supportsPublicRead(tool) || row.publicRepositoryId() == null || row.publicRepositoryId() <= 0) {
                throw new McpFailure(Reason.DENIED);
            }
            McpTrace.verify(after, row.authenticatedVerification());
            verifyRepository(adapter, tool.form().repository(), row.publicRepositoryId(),
                    row.authenticatedVerification() ? token : null, deadline);
            McpTrace.enter(after ? Phase.DELIVER_CHECK : Phase.SEND_CHECK);
            guard.run();
        };
        String result = client.invoke(server, token, tool, checked, () -> dispatch.accept(false));
        dispatch.accept(true);
        McpFailure.require(result != null && !result.isBlank());
        return new Outcome(true, result);
    }

    /** 初次授权记录编号，执行时必须与原编号一致。失败提示与真实请求共用同一核验目标。 */
    private long verifyRepository(McpAdapter adapter, String repository, Long expected, String token, long deadline) {
        var target = adapter.verification(repository);
        try {
            // 目标必须与管理端展示的令牌接收域名一致，不能由后续适配器临时换址。
            if (token != null && !target.uri().getHost().equals(adapter.verificationHost())) {
                throw new McpFailure(Reason.DENIED);
            }
            long id = client.publicRepositoryId(target, token, deadline);
            if (expected != null && expected != id) throw new McpFailure(Reason.DENIED);
            return id;
        } catch (McpFailure failure) {
            throw failure.duringVerification(target, token != null);
        }
    }

    /** 模型读回本轮证据或复用审批凭据时也必须持有同一个仍有效的工具授权。 */
    void verify(long tenant, Row row, Tool tool) {
        if (tenant != TenantSkillScope.checkUser(tenants) || !directory.usable(tenant, row)
                || !row.equals(directory.require(tenant, row.id(), row.revision()))
                || !tool.equals(McpDirectory.authorized(row, tool.name()))) {
            throw new BusinessException(403, "MCP 服务或工具授权已变化");
        }
    }

    /** 内置演示只使用内存中的构造样本，不消耗真实服务配额。 */
    public List<Tool> demoTools() {
        directory.tenant();
        return client.demoTools();
    }

    /** 演示不能选择实际服务、传入业务参数或提交任意工具。 */
    public Outcome demo(String name) {
        directory.tenant();
        try {
            return new Outcome(true, client.demo(name));
        } catch (McpFailure unsupported) {
            throw new BusinessException(400, "请选择支持的只读演示工具");
        }
    }

    private String acquire(long tenant, Row row) {
        if (!directory.usable(tenant, row)) throw new McpFailure(Reason.DISABLED);
        String token = directory.token(tenant, row);
        if (mapper.acquire(tenant, null, PER_MINUTE) != 1) throw new McpFailure(Reason.LIMITED);
        return token;
    }

    /** 先持久化最小审计。原始异常可能包含请求头或报文，只向用户返回本地分类。 */
    private Outcome audit(long tenant, String tool, String service, Supplier<Outcome> work) {
        return audit(tenant, tool, service, null, null, work);
    }

    private Outcome audit(long tenant, String tool, String service, String remoteTool, Origin origin, Supplier<Outcome> work) {
        String key = UUID.randomUUID().toString();
        try (var trace = new McpTrace()) {
            if (mapper.beginCall(tenant, UserContext.getCurrentUserId(), key, tool, service, remoteTool,
                    origin == null ? null : origin.runId()) != 1) throw auditError();
            return audited(tenant, key, tool, origin, work, trace, false);
        }
    }

    private Outcome audited(long tenant, String key, String tool, Origin origin, Supplier<Outcome> work,
                            McpTrace trace, boolean patrol) {
        String result = Reason.UNAVAILABLE.name();
        String timeoutDetail = null;
        try {
            Outcome outcome = work.get();
            result = outcome.success() ? "SUCCESS" : "NOT_FOUND";
            return outcome;
        } catch (McpFailure failure) {
            result = failure.reason.name();
            timeoutDetail = failure.timeoutDetail;
            trace.limitedUntil(failure.retryEpochSecond());
            // 仓库转私有、编号变化或凭据被撤销时阻止后续周期。finally 仍保存本次失败和用量。
            if (patrol && (failure.reason == Reason.DENIED || failure.reason == Reason.CREDENTIAL
                    || failure.reason == Reason.DISABLED)) {
                throw new BusinessException(403, "GitHub 仓库或服务授权已失效");
            }
            // 仓库核验与 MCP 请求可能使用不同的域名。只在本轮提示中区分，审计沿用本地分类。
            if (failure.verificationHost != null) return missing(tool, failure.reason, failure.verificationMessage());
            if (timeoutDetail != null) return missing(tool, failure.reason, timeoutDetail + "，已耗时 " + trace.elapsed() + " 毫秒");
            return missing(tool, failure.reason);
        } catch (BusinessException denied) {
            result = Reason.DENIED.name();
            return missing(tool, Reason.DENIED);
        } catch (RuntimeException failure) {
            log.warn("MCP 请求未完成 requestKey={} type={}", key, failure.getClass().getSimpleName());
            return missing(tool, Reason.UNAVAILABLE);
        } finally {
            int elapsed = trace.elapsed();
            if (mapper.finishCall(tenant, key, result, elapsed, timeoutDetail, trace.snapshot(origin, elapsed)) != 1) {
                throw auditError();
            }
        }
    }

    private Receipt execute(long tenant, long user, long instance, long record, Setting setting) {
        var target = directory.bound(tenant, setting);
        if (target == null) throw new McpFailure(Reason.DISABLED);
        var server = target.server();
        Long agent = agentId(tenant);
        if (agent == null) throw new McpFailure(Reason.DENIED);
        var source = sources.getObject();
        String digest = source.authorize(tenant, server.callbackId(), instance, record);
        String token = directory.credential(target);
        if (token == null) throw new McpFailure(Reason.CREDENTIAL);
        if (mapper.acquire(tenant, setting.revision(), PER_MINUTE) != 1) {
            throw new McpFailure(setting.equals(current(tenant)) ? Reason.LIMITED : Reason.DISABLED);
        }
        Runnable recheck = () -> {
            if (!setting.equals(current(tenant)) || !target.equals(directory.bound(tenant, setting))) {
                throw new McpFailure(Reason.DISABLED);
            }
            if (!token.equals(directory.credential(target))) throw new McpFailure(Reason.CREDENTIAL);
            if (tenant != tenant("ai:mcp:use") || user != UserContext.getCurrentUserId()
                    || !agent.equals(agentId(tenant))
                    || !digest.equals(source.authorize(tenant, server.callbackId(), instance, record))) {
                throw new McpFailure(Reason.DENIED);
            }
        };
        var scope = new ToolExecutionContext(user, tenant, McpReceiptSource.SOURCE, "workflow-instance",
                Long.toString(instance));
        var lookup = new ScopedReadTool(McpReceiptSource.TOOL, scope, () ->
                new AgentToolOutput(Map.of(), target.row() == null
                        ? client.lookup(server, token, digest, recheck)
                        : client.lookupManaged(server, token, target.receipt(), digest, recheck), "已查询接收方回执"));
        var tools = registry.businessRun(List.of(lookup)).forAgent(agent, null, scope);
        var output = (AgentToolOutput) tools.execute(TOOL, Map.of(), scope);
        // 调用途中停用、撤权或出现新投递时，丢弃已返回的旧回执。
        McpTrace.enter(Phase.RECHECK);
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

    private static Outcome missing(String tool, Reason reason) {
        return missing(tool, reason, reason.message);
    }

    private static Outcome missing(String tool, Reason reason, String message) {
        // 用结构化业务码区分失权和超时。保留本地诊断信息，进度卡只投影分类，管理端试查沿用 Outcome。
        if (AGENT_CALL.equals(tool) && reason == Reason.TIMEOUT) {
            throw new BusinessException(504, message + "。");
        }
        if (AGENT_CALL.equals(tool) && reason == Reason.DENIED) {
            throw new BusinessException(403, message + "。");
        }
        return missing(tool, message);
    }

    private static Outcome missing(String tool, String detail) {
        String message = detail + "。";
        if (TOOL.equals(tool)) message = "未取得接收方回执。" + message + "本地投递结果不变。";
        return new Outcome(false, message);
    }

    private static BusinessException auditError() {
        return new BusinessException("MCP 调用审计不可用，无法展示查询结果");
    }
}
