package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Binding;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Directory;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Identity;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Option;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Save;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Stored;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Trial;
import com.forge.modules.ai.dto.agent.BotIdentityDtos.Usage;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.entity.AiBotExecution;
import com.forge.modules.ai.mapper.AiBotIdentityMapper;
import com.forge.modules.ai.mapper.AiMcpMapper;
import com.forge.modules.ai.mapper.AiMcpServiceMapper;
import com.forge.modules.system.api.tenant.TenantApi;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** 租户级非登录服务身份。管理权与执行权分离，不从负责人或个人对话的工具白名单推导任何授权。 */
@Service
@RequiredArgsConstructor
public class BotIdentityService {
    private static final Set<String> LISTS = Set.of("list_issues", "list_pull_requests", "list_commits");
    private final AiBotIdentityMapper identities;
    private final AiMcpMapper calls;
    private final AiMcpServiceMapper services;
    private final McpDirectory directory;
    private final McpProperties properties;
    private final TenantProperties tenants;
    private final TenantApi tenantApi;
    private final ScheduleClock clock;

    /** 一次准入的服务端快照。只有事务提交后才能交给执行器，不接受客户端传入。 */
    record Permit(long tenant, long identity, int revision, String key, Row service, Tool tool, int remaining) {}

    /** 同一编码绑定租户、服务、仓库及契约。服务版本变动也要求操作者重新确认。 */
    private record Candidate(Row service, Tool tool) {
        Binding binding() { return new Binding(tool.form().agentCode(), service.revision()); }

        Option option() {
            return new Option(binding(), service.code(), service.name(), tool.name(),
                    McpAdapters.resolve(service.endpoint()).title(tool.name()), tool.form().repository(),
                    service.authenticatedVerification());
        }
    }

    /** 仅返回本地授权及本页当日额度。旧绑定无效时保留计数提示，不返回旧仓库名或凭据。 */
    public Directory list(int page, int size) {
        long tenant = management();
        var day = clock.now().toLocalDate();
        var options = candidates(tenant);
        var valid = options.stream().map(Candidate::binding).collect(Collectors.toSet());
        var rows = identities.list(tenant, (long) (page - 1) * size, size);
        Map<Long, Integer> usage = rows.isEmpty() ? Map.of() : identities.usage(tenant,
                rows.stream().map(Stored::id).toList(), day).stream().collect(Collectors.toMap(Usage::identityId, Usage::used));
        var items = rows.stream().map(row -> {
            var saved = bindings(row);
            var current = saved.stream().filter(valid::contains).toList();
            return new Identity(Long.toString(row.id()), row.name(), row.enabled(), row.revision(), row.dailyLimit(),
                    usage.getOrDefault(row.id(), 0), current, saved.size() - current.size());
        }).toList();
        return new Directory(items, identities.count(tenant), day, properties.onlineAllowed(),
                options.stream().map(Candidate::option).toList());
    }

    /** 名称和授权按同一版本保存。创建不会写入系统账号或绑定现有岗位。 */
    @Transactional(rollbackFor = Exception.class)
    public void save(Long id, Save input) {
        long tenant = management();
        long user = UserContext.getCurrentUserId();
        if (id != null) require(tenant, id, input.revision(), true);
        else if (input.revision() != 0) throw conflict();
        if (input.enabled() && input.bindings().isEmpty()) throw new BusinessException(400, "启用前请至少选择一项工具");
        if (!input.bindings().isEmpty()) resolve(tenant, input.bindings());
        var normalized = new Save(input.revision(), input.name().strip(), input.enabled(), input.dailyLimit(), input.bindings());
        var json = AgentJson.write(input.bindings());
        try {
            int changed = id == null ? identities.create(tenant, user, normalized, json)
                    : identities.edit(tenant, user, id, normalized, json);
            if (changed != 1) throw conflict();
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "当前租户已有同名服务身份");
        }
    }

    /** 无需解析工具目录或访问远端，即使服务已删除或部署开关关闭也可紧急停用。 */
    @Transactional(rollbackFor = Exception.class)
    public void disable(long id, int revision) {
        long tenant = management();
        require(tenant, id, revision, true);
        if (identities.disable(tenant, UserContext.getCurrentUserId(), id, revision) != 1) throw conflict();
    }

    /** 管理端验证独立鉴权。业务身份由租户和身份行确定，管理员仅作为本次操作的发起人留痕。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public Permit reserveTrial(long id, Trial input) {
        long tenant = management();
        if (!AssistantAccess.has("ai:bot:run", "ai:mcp:debug")) throw new BusinessException(403, "无权验证 BOT 调用");
        var identity = require(tenant, id, input.revision(), true);
        if (!identity.enabled()) throw new BusinessException(403, "服务身份已停用");
        var target = resolve(tenant, bindings(identity)).stream().filter(c -> c.binding().equals(input.binding()))
                .findFirst().orElseThrow(BotIdentityService::denied);
        return admit(tenant, identity, target, UserContext.getCurrentUserId(), null, input.requestId().toString(), 1,
                clock.now().toLocalDate());
    }

    /** 启动时静态核对模板声明，不能注册身份网关尚未适配的工具。实际使用仍须逐次验证租户授权。 */
    public static boolean supports(Set<String> tools) {
        return tools != null && !tools.isEmpty() && tools.stream().allMatch(name -> name != null && LISTS.contains(name));
    }

    /** 仅校验本租户已保存的身份与全部授权。供岗位配置、每轮模型调用前及查阅历史结果时复核。 */
    public void checkAssignment(Long id, Integer revision, Set<String> supportedTools) {
        var identity = assigned(id, revision, false);
        var grants = resolve(TenantSkillScope.current(tenants), bindings(identity));
        // 不静默忽略超出模板能力的授权，确保随后逐项准入的工具与本次模板完全相容。
        if (grants.stream().anyMatch(grant -> !supportedTools.contains(grant.tool().name()))) throw denied();
        if (grants.size() > identity.dailyLimit()) throw new BusinessException(400, "服务身份每日上限不足一轮巡检");
    }

    private Stored assigned(Long id, Integer revision, boolean lock) {
        if (id == null || revision == null) throw denied();
        long tenant = TenantSkillScope.current(tenants);
        var identity = require(tenant, id, revision, lock);
        if (!identity.enabled() || bindings(identity).isEmpty()) throw denied();
        return identity;
    }

    /** 按已领取的尝试一次准入一个工具。锁内核对剩余工具所需次数，已知日额度不足时不开始部分查询。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public Permit reservePatrol(AiBotExecution attempt, int index) {
        long tenant = TenantSkillScope.current(tenants);
        if (tenant != attempt.getTenantId() || attempt.getId() == null || UserContext.get() != null) throw denied();
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        var deadline = identities.lockAttempt(tenant, attempt);
        if (deadline == null) throw denied();
        var identity = assigned(attempt.getIdentityId(), attempt.getIdentityRevision(), true);
        var grants = resolve(tenant, bindings(identity));
        if (index < 0 || index >= grants.size()) throw denied();
        // 等锁可能跨越截止时刻或上海零点。只取一次时钟，检查与记账必须使用同一预算日。
        var now = clock.now();
        if (!now.isBefore(deadline) || !now.toLocalDate().equals(attempt.getBudgetDay())) {
            throw new BusinessException(408, "巡检已超时或跨日");
        }
        var target = grants.get(index);
        String key = "patrol:" + attempt.getId() + ":" + target.tool().name();
        return admit(tenant, identity, target, attempt.getOwnerId(), attempt.getId(), key, grants.size() - index, now.toLocalDate());
    }

    /** 在服务身份锁内统一登记手动验证和巡检尝试，全部版本共用同一预算。 */
    private Permit admit(long tenant, Stored identity, Candidate target, long actor, Long execution,
                         String requestId, int remaining, LocalDate day) {
        long id = identity.id();
        // 使用持锁时确定的上海日期，按所有版本统计。READ_COMMITTED 避免等锁后沿用早于上次提交的快照。
        int used = identities.usage(tenant, List.of(id), day).stream().mapToInt(Usage::used).sum();
        if (used + remaining > identity.dailyLimit()) throw new BusinessException(429, "该服务身份今日的 MCP 调用额度不足");
        String key = UUID.nameUUIDFromBytes(("BOT:" + tenant + ":" + id + ":" + requestId)
                .getBytes(StandardCharsets.UTF_8)).toString();
        // 本地审计、身份预算和租户共享限流原子提交。重放或限流失败回滚整次准入，外呼失败则保留次数。
        try {
            if (identities.begin(tenant, actor, identity, day, key,
                    target.service().code(), target.tool().name(), execution) != 1) throw conflict();
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(409, "本次调用已提交，请查看 MCP 调用记录");
        }
        if (calls.acquire(tenant, null, McpService.PER_MINUTE) != 1) {
            throw new BusinessException(429, "租户 MCP 调用过于频繁或限流设置不可用");
        }
        return new Permit(tenant, id, identity.revision(), key, target.service(), target.tool(), remaining);
    }

    /** 执行中不依赖登录用户。每次都读取原租户、原身份和原服务版本，阻断停用后再启用及撤销再授权。 */
    void recheck(Permit permit) {
        long tenant = TenantSkillScope.current(tenants);
        if (tenant != permit.tenant()) throw denied();
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        var identity = require(tenant, permit.identity(), permit.revision(), false);
        var row = services.find(tenant, permit.service().id());
        if (!identity.enabled() || !permit.service().equals(row) || !directory.usable(tenant, row)
                || !permit.tool().equals(McpDirectory.authorized(row, permit.tool().name()))
                || !bindings(identity).contains(new Candidate(row, permit.tool()).binding())) throw denied();
    }

    private long management() {
        if (!AssistantAccess.has("ai:bot:query", "ai:bot:identity")) throw new BusinessException(403, "无权管理 BOT 服务身份");
        long tenant = directory.tenant("ai:mcp:manage");
        if (Boolean.TRUE.equals(tenants.getEnable())) tenantApi.validTenant(tenant);
        return tenant;
    }

    private Stored require(long tenant, long id, int revision, boolean lock) {
        var identity = identities.find(tenant, id, lock);
        if (identity == null) throw new BusinessException(404, "服务身份不存在");
        if (identity.revision() != revision) throw conflict();
        return identity;
    }

    /** 不接受远端自称只读的任意工具。仅选用官方适配器、已核验的公开仓库和支持单条查询的契约。 */
    private List<Candidate> candidates(long tenant) {
        var result = new ArrayList<Candidate>();
        for (var row : directory.available(tenant)) {
            var adapter = McpAdapters.resolve(row.endpoint());
            if (!(adapter instanceof GitHubMcpAdapter) || row.publicRepositoryId() == null || row.publicRepositoryId() < 1) continue;
            var grants = McpDirectory.grants(row);
            for (var tool : McpDirectory.tools(row)) {
                if (!LISTS.contains(tool.name()) || !grants.contains(tool.name()) || !adapter.supportsPublicRead(tool)
                        || tool.form().agentCode() == null) continue;
                try {
                    McpArguments.validate(adapter, tool, Map.of("perPage", 1));
                    result.add(new Candidate(row, tool));
                } catch (BusinessException incompatible) {
                    // 旧契约不可用于固定的单条验证，需先重新发现并授权。
                }
            }
        }
        return result;
    }

    /** 一份身份只服务一个仓库。跨服务组合也必须匹配已核验的仓库编号和名称。 */
    private List<Candidate> resolve(long tenant, List<Binding> bindings) {
        var catalog = candidates(tenant);
        var names = new HashSet<String>();
        var result = new ArrayList<Candidate>();
        for (var binding : bindings) {
            var item = catalog.stream().filter(c -> c.binding().equals(binding)).findFirst()
                    .orElseThrow(BotIdentityService::denied);
            if (!names.add(item.tool().name())) throw new BusinessException(400, "同一工具只能选择一个服务");
            if (!result.isEmpty() && (!item.service().publicRepositoryId().equals(result.getFirst().service().publicRepositoryId())
                    || !item.tool().form().repository().equals(result.getFirst().tool().form().repository()))) {
                throw new BusinessException(400, "一个服务身份只能授权同一公开仓库的工具");
            }
            result.add(item);
        }
        return result;
    }

    private static List<Binding> bindings(Stored row) {
        try {
            return List.of(AgentJson.readCommand(row.bindingsJson(), Binding[].class));
        } catch (JacksonException invalid) {
            throw denied();
        }
    }

    private static BusinessException denied() {
        return new BusinessException(403, "服务或工具授权已失效，请刷新并重新选择公开仓库工具");
    }

    private static BusinessException conflict() {
        return new BusinessException(409, "服务身份已更新，请刷新后再操作");
    }
}
