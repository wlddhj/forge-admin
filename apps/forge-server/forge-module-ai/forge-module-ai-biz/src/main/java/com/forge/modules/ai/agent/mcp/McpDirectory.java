package com.forge.modules.ai.agent.mcp;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.CryptoUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.mcp.McpFailure.Reason;
import com.forge.modules.ai.agent.mcp.McpProperties.Server;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Directory;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Grant;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Item;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Row;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Save;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDtos.Change;
import com.forge.modules.ai.dto.agent.McpDtos.Option;
import com.forge.modules.ai.dto.agent.McpDtos.Setting;
import com.forge.modules.ai.mapper.AiMcpServiceMapper;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** 管理租户在线服务和授权。写操作只处理本地登记，调用远端必须在事务之外。 */
@Service
@RequiredArgsConstructor
public class McpDirectory {
    private final TenantProperties tenants;
    private final McpProperties properties;
    private final AiMcpServiceMapper services;
    private final CryptoUtils crypto;

    /** 只返回本租户的登记和发现结果，地址只有登记人员可见。 */
    public Directory list() {
        long tenant = tenant();
        boolean editor = AssistantAccess.has("ai:mcp:register");
        return new Directory(properties.onlineAllowed(), services.list(tenant).stream().map(row -> {
            var adapter = McpAdapters.resolve(row.endpoint());
            return new Item(Long.toString(row.id()), row.code(), row.name(), editor ? row.endpoint() : null,
                    Objects.toString(row.callbackId(), null), tools(row), grants(row), row.checkedAt(), row.revision(),
                    row.timeoutSeconds(), server(tenant, row).effectiveTimeoutSeconds(), row.publicRepositoryId() != null,
                    adapter.id(), row.authenticatedVerification(), adapter.verificationHost());
        }).toList());
    }

    /** 服务编码不可修改且不能覆盖运维登记。只写密文，改址必须提供新凭据。 */
    @Transactional(rollbackFor = Exception.class)
    public void save(Long id, Save input) {
        long tenant = tenant("ai:mcp:register");
        long user = UserContext.getCurrentUserId();
        if (properties.reserved(tenant, input.code())) throw new BusinessException("该编码已由部署环境保留");
        if (!McpProperties.validTimeout(input.timeoutSeconds())) throw new BusinessException("整轮调用超时须为 1 至 60 秒");
        if (!McpEndpoint.valid(input.endpoint())) throw new BusinessException("请输入公网 HTTPS 域名地址，仅支持 443 端口，不含账户、查询串或片段");
        if (id == null && input.revision() != null || id != null && input.revision() == null) throw conflict();
        var old = id == null ? null : require(tenant, id, input.revision());
        if (old != null && !old.code().equals(input.code())) throw new BusinessException("服务编码不可更改");
        String token = input.token();
        if (old != null && (token == null || token.isEmpty())) {
            if (!old.endpoint().equals(input.endpoint())) throw new BusinessException("更换地址时必须重新填写令牌");
            // 只调时限不改变服务身份，无须解密令牌或清空已验证的工具、仓库和回执绑定。
            if (old.name().equals(input.name().strip()) && Objects.equals(old.callbackId(), input.callbackId())
                    && !Objects.equals(old.timeoutSeconds(), input.timeoutSeconds())) {
                check(services.updateTimeout(tenant, user, old, input.timeoutSeconds()));
                return;
            }
            try {
                token = token(tenant, old);
            } catch (McpFailure failure) {
                throw new BusinessException("原凭据不可用，请填写新令牌");
            }
        }
        if (!McpProperties.validToken(token)) throw new BusinessException("请填写有效的只读令牌，无需 Bearer 前缀");
        var row = new Row(id == null ? 0 : id, input.code(), input.name().strip(), input.endpoint(), input.callbackId(),
                null, null, null, old == null ? 0 : old.revision(), input.timeoutSeconds(), null, false);
        String cipher = crypto.encrypt(identity(tenant, row) + token);
        if (old == null) {
            try {
                check(services.create(tenant, user, row, cipher));
            } catch (DuplicateKeyException duplicate) {
                throw new BusinessException(409, "该服务编码已存在，请换一个编码");
            }
            // 与 6B 共享标准版本的限流窗口。已有回执选择和配额保持不变。
            services.ensureSetting(tenant, user);
        } else {
            check(services.edit(tenant, user, row, cipher));
            unbind(tenant, user, old);
        }
    }

    /** 删除与撤销回执绑定同事务完成，重建同名服务不会继承原有凭据或授权。 */
    @Transactional(rollbackFor = Exception.class)
    public void remove(long id, int revision) {
        long tenant = tenant("ai:mcp:register");
        var row = require(tenant, id, revision);
        long user = UserContext.getCurrentUserId();
        check(services.remove(tenant, user, row));
        unbind(tenant, user, row);
    }

    /** 锁定本轮申请的核验方式。仅减少原仓库授权时可沿用已核验编号，不能借此增加工具或复用令牌。 */
    record GrantCheck(Row row, Long retainedRepositoryId, boolean authenticatedVerification) {}

    /** 先检查授权范围再允许发起仓库核验，拒绝为不支持的服务、无效工具和过期版本发起外呼。 */
    GrantCheck validateGrant(long tenant, long id, Grant input) {
        var row = require(tenant, id, input.revision());
        var catalog = tools(row);
        var eligible = catalog.stream().filter(Tool::allowed).map(Tool::name).toList();
        var selected = input.tools();
        if (selected.size() != new HashSet<>(selected).size() || !eligible.containsAll(selected)
                || !selected.isEmpty() && (!usable(tenant, row) && !grants(row).containsAll(selected))) {
            throw new BusinessException(403, "请仅选择当前服务已发现且允许使用的工具");
        }
        if (AgentJson.write(selected).length() > 512) throw new BusinessException("已选工具名称过长，请减少授权数量");
        boolean authenticated = Boolean.TRUE.equals(input.authenticatedVerification());
        if (!Boolean.TRUE.equals(input.publicRead())) {
            if (authenticated) throw new BusinessException(400, "仅在申请公开仓库免审批时可选择认证核验");
            return new GrantCheck(row, null, false);
        }
        var requested = catalog.stream().filter(t -> selected.contains(t.name())).toList();
        var adapter = McpAdapters.resolve(row.endpoint());
        if (selected.isEmpty() || requested.stream().anyMatch(t -> !adapter.supportsPublicRead(t))) {
            throw new BusinessException(403, "该服务或所选工具不支持公开仓库免审批");
        }
        if (authenticated && adapter.verificationHost() == null) {
            throw new BusinessException(403, "该服务不支持使用令牌核验仓库");
        }
        var repo = adapter.repository(input.repository());
        var previous = grants(row);
        // 取消令牌复用或仅缩小原授权不能依赖网络。新启用认证即使减少了工具，也必须先核验凭据。
        boolean withdrawToken = row.authenticatedVerification() && !authenticated;
        boolean fewerTools = selected.size() < previous.size() && authenticated == row.authenticatedVerification();
        if (row.publicRepositoryId() != null && (withdrawToken || fewerTools) && previous.containsAll(selected)
                && requested.stream().allMatch(t -> repo.equals(t.form().repository()) && t.form().agentCode() != null)) {
            return new GrantCheck(row, row.publicRepositoryId(), authenticated);
        }
        if (!usable(tenant, row)) throw new BusinessException(403, "服务停用期间只能撤销授权");
        return new GrantCheck(row, null, authenticated);
    }

    /** 仅提交服务端核验结果。外呼结束后重新校验租户、权限和原版本，防止核验期间被换仓或撤权。 */
    @Transactional(rollbackFor = Exception.class)
    public void grant(long tenant, GrantCheck checked, Grant input, Long publicRepositoryId) {
        var row = checked.row();
        if (tenant != tenant("ai:mcp:manage") || !checked.equals(validateGrant(tenant, row.id(), input))) throw conflict();
        if (Boolean.TRUE.equals(input.publicRead()) != (publicRepositoryId != null)
                || publicRepositoryId != null && publicRepositoryId <= 0) throw conflict();
        // 关闭资格或同名仓库重建时轮换工具编码，原白名单中的 NONE 不能在下次开启后自动恢复。
        boolean rotate = row.publicRepositoryId() != null && !row.publicRepositoryId().equals(publicRepositoryId);
        var adapter = McpAdapters.resolve(row.endpoint());
        var catalog = tools(row).stream().map(t -> bind(tenant, row, adapter, t, input.tools().contains(t.name()),
                input.repository(), rotate)).toList();
        persist(tenant, row, AgentJson.write(catalog), input.tools(), false, publicRepositoryId, checked.authenticatedVerification());
    }

    /** 仅接收内部测试产生的安全快照。保留名称和契约均未改变的原授权，绝不自动授权新工具。 */
    @Transactional(rollbackFor = Exception.class)
    public void discovered(long tenant, Row row, List<Tool> discovered) {
        if (tenant != tenant("ai:mcp:register") || !usable(tenant, row)) throw conflict();
        var previous = tools(row);
        var granted = grants(row);
        var retained = new ArrayList<String>();
        var catalog = new ArrayList<Tool>();
        for (var tool : discovered) {
            var prior = previous.stream().filter(t -> t.name().equals(tool.name())).findFirst().orElse(null);
            if (tool.allowed() && prior != null && prior.allowed() && granted.contains(tool.name())
                    && unbound(prior).equals(tool)) {
                retained.add(tool.name());
                catalog.add(prior);
            } else catalog.add(tool);
        }
        // 重新发现只保留契约不变的已授权工具。最后一个授权失效时一并关闭免审批资格。
        persist(tenant, row, AgentJson.write(catalog), retained, true,
                retained.isEmpty() ? null : row.publicRepositoryId(), row.authenticatedVerification());
    }

    /** 授权实例的工具编码与服务、首次授权版本及仓库绑定。撤权后重新勾选不会恢复旧 Agent 白名单。 */
    private Tool bind(long tenant, Row row, McpAdapter adapter, Tool tool, boolean selected, String repository, boolean rotate) {
        if (tool.form() == null) return tool;
        if (!selected) return unbound(tool);
        var form = tool.form();
        if (!adapter.accepts(tool)) throw new BusinessException(403, "服务与工具契约不匹配，请重新测试连接");
        String repo = adapter.repositoryRead(tool) ? adapter.repository(repository) : null;
        boolean same = form.agentCode() != null && Objects.equals(repo, form.repository());
        if (same && !rotate) return tool;
        if (!same && !usable(tenant, row)) throw new BusinessException(403, "服务停用期间只能撤销授权");
        String key = DigestUtil.sha256Hex(tenant + ":" + row.id() + ":" + row.revision() + ":" + tool.name()
                + ":" + repo + ":" + tool.fingerprint()).substring(0, 20);
        String code = "mcp_" + tool.name().substring(0, Math.min(38, tool.name().length())) + "_" + key;
        return new Tool(tool.name(), tool.title(), null, tool.fingerprint(), form.bind(repo, code));
    }

    private static Tool unbound(Tool tool) {
        if (tool.form() == null) return tool;
        return new Tool(tool.name(), tool.title(), tool.reason(), tool.fingerprint(),
                tool.form().bind(null, null));
    }

    /** 编号与许可按同一服务版本写入。最后一个工具失效或关闭免审批时，不能留下跨域发送凭据的许可。 */
    private void persist(long tenant, Row row, String catalog, List<String> selected, boolean tested,
                         Long publicRepositoryId, boolean authenticatedVerification) {
        long user = UserContext.getCurrentUserId();
        if (catalog.getBytes(StandardCharsets.UTF_8).length > 65535) throw new McpFailure(Reason.TOO_LARGE);
        check(services.tools(tenant, user, row, catalog, AgentJson.write(selected), tested, publicRepositoryId,
                publicRepositoryId != null && authenticatedVerification));
        if (!selected.contains(McpTools.RECEIPT)) unbind(tenant, user, row);
    }

    long tenant(String... additional) {
        if (!AssistantAccess.has("ai:mcp:query") || !AssistantAccess.has(additional)) {
            throw new BusinessException(403, "无权操作当前租户的 MCP 服务");
        }
        return TenantSkillScope.checkUser(tenants);
    }

    Row require(long tenant, long id, int revision) {
        var row = services.find(tenant, id);
        if (row == null) throw new BusinessException(404, "服务不存在");
        if (row.revision() != revision) throw conflict();
        return row;
    }

    boolean usable(long tenant, Row row) {
        return properties.onlineAllowed() && !properties.reserved(tenant, row.code());
    }

    /** 服务与令牌不能跨租户、编码、地址或回调复用。密文损坏时不回退为明文或环境令牌。 */
    String token(long tenant, Row row) {
        String cipher = services.credential(tenant, row);
        if (crypto.isEncrypted(cipher)) {
            try {
                String decoded = crypto.decrypt(cipher);
                String prefix = identity(tenant, row);
                if (decoded.startsWith(prefix) && McpProperties.validToken(decoded.substring(prefix.length()))) {
                    return decoded.substring(prefix.length());
                }
            } catch (IllegalStateException invalid) {
                throw new McpFailure(Reason.CREDENTIAL);
            }
        }
        throw new McpFailure(Reason.CREDENTIAL);
    }

    private static String identity(long tenant, Row row) {
        return "mcp:" + server(tenant, row).fingerprint() + ":";
    }

    static Server server(long tenant, Row row) {
        return new Server(tenant, row.code(), row.name(), row.callbackId(), row.endpoint(), row.timeoutSeconds());
    }

    /** 6B+ 版本的快照没有参数表单，旧授权不能凭升级变成动态工具。 */
    private record LegacyTool(String name, String title, String reason, String fingerprint) {}

    static List<Tool> tools(Row row) {
        if (row.catalog() == null) return List.of();
        try {
            return List.of(AgentJson.readCommand(row.catalog(), Tool[].class));
        } catch (JacksonException missingForm) {
            // 严格反序列化旧格式。未知字段或混合格式仍会失败，不能绕过当前授权。
            return List.of(AgentJson.readCommand(row.catalog(), LegacyTool[].class)).stream()
                    .map(t -> new Tool(t.name(), t.title(), t.reason(), t.fingerprint())).toList();
        }
    }

    /** 只取可用的授权快照，供租户白名单和对话目录使用。 */
    List<Row> available(long tenant) {
        if (!properties.onlineAllowed()) return List.of();
        return services.list(tenant).stream().filter(row -> usable(tenant, row)).toList();
    }

    static List<String> grants(Row row) {
        return List.of(AgentJson.readCommand(row.grants(), String[].class));
    }

    static Tool authorized(Row row, String name) {
        if (!grants(row).contains(name)) return null;
        return tools(row).stream().filter(Tool::allowed).filter(t -> t.name().equals(name)).findFirst().orElse(null);
    }

    /** 两种来源独立解析。预置地址只读环境令牌，在线地址只读对应行的加密凭据。 */
    record Target(Server server, Row row, Tool receipt) {}

    List<Option> options(long tenant) {
        var result = new ArrayList<Option>();
        properties.approved(tenant).forEach(s -> result.add(new Option(s.code(), s.name(), s.callbackId().toString(),
                properties.token(s) != null, null, null)));
        if (properties.onlineAllowed()) {
            services.list(tenant).stream().filter(r -> eligible(tenant, r)).forEach(r -> result.add(
                    new Option(r.code(), r.name(), r.callbackId().toString(), true, Long.toString(r.id()), r.revision())));
        }
        return result;
    }

    private boolean eligible(long tenant, Row row) {
        return usable(tenant, row) && row.callbackId() != null && authorized(row, McpTools.RECEIPT) != null;
    }

    /** 选择回执服务时通过行锁保护编辑和撤权，避免确认框中看到的服务已经被同名新登记替换。 */
    Target select(long tenant, Change change) {
        var target = target(tenant, change.serviceCode(), true);
        if (target == null) throw new BusinessException(403, "该服务未在当前租户授权回执查询");
        var row = target.row();
        if (row == null ? change.serviceId() != null || change.serviceRevision() != null
                : !Long.toString(row.id()).equals(change.serviceId()) || !Integer.valueOf(row.revision()).equals(change.serviceRevision())) {
            throw conflict();
        }
        return target;
    }

    Target bound(long tenant, Setting setting) {
        if (setting.serviceCode() == null) return null;
        Target target = target(tenant, setting.serviceCode(), false);
        return target != null && fingerprint(target).equals(setting.bindingHash()) ? target : null;
    }

    static String fingerprint(Target target) {
        if (target.row() == null) return target.server().fingerprint();
        return managedHash(target.server().tenantId(), target.row());
    }

    private static String managedHash(long tenant, Row row) {
        return DigestUtil.sha256Hex("managed|" + row.id() + "|" + server(tenant, row).fingerprint());
    }

    /** 预置服务可能后来占用相同编码，不能仅凭编码解除绑定。 */
    private void unbind(long tenant, long user, Row original) {
        services.unbind(tenant, user, original.code(), managedHash(tenant, original));
    }

    private Target target(long tenant, String code, boolean lock) {
        if (properties.reserved(tenant, code)) {
            return properties.approved(tenant).stream().filter(s -> code.equals(s.code()))
                    .map(s -> new Target(s, null, null)).findFirst().orElse(null);
        }
        var row = lock ? services.lock(tenant, code) : services.byCode(tenant, code);
        if (row == null || !row.code().equals(code) || !eligible(tenant, row)) return null;
        return new Target(server(tenant, row), row, authorized(row, McpTools.RECEIPT));
    }

    String credential(Target target) {
        return target.row() == null ? properties.token(target.server()) : token(target.server().tenantId(), target.row());
    }

    private static void check(int affected) {
        if (affected != 1) throw conflict();
    }

    private static BusinessException conflict() {
        return new BusinessException(409, "服务登记已变更，请刷新后再试");
    }
}
