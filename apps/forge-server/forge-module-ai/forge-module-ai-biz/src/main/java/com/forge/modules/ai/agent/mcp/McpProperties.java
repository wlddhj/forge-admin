package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.dto.agent.McpDirectoryDtos;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/** 运维预置的 6B 服务仍需显式开启。6B+ 在线登记独立管理，运维可统一禁止所有外呼。 */
@Component
@ConfigurationProperties(prefix = "forge.ai.mcp")
@Getter
@Setter
public class McpProperties {
    static final int DEFAULT_TIMEOUT_SECONDS = 6;
    private static final int GITHUB_TIMEOUT_SECONDS = 20;

    /** 空值保留在线登记入口，显式 false 是所有外部服务的紧急开关。 */
    private Boolean enabled;
    private List<Server> servers = List.of();

    /** 原有预置服务默认保持关闭。 */
    public boolean isEnabled() { return Boolean.TRUE.equals(enabled); }

    /** 无预置服务的部署也能在线登记，未经测试和授权没有可执行工具。 */
    boolean onlineAllowed() { return !Boolean.FALSE.equals(enabled); }

    /** 即使预置服务当前停用，也保留其编码，避免不同来源的凭据相互替代。 */
    boolean reserved(long tenant, String code) {
        return servers != null && servers.stream().filter(Objects::nonNull)
                .anyMatch(s -> Long.valueOf(tenant).equals(s.tenantId()) && code.equals(s.code()));
    }

    /** 空值跟随默认策略，显式配置必须落在管理端和预置服务共享的范围内。 */
    static boolean validTimeout(Integer seconds) {
        return seconds == null || seconds >= 1 && seconds <= McpDirectoryDtos.MAX_TIMEOUT_SECONDS;
    }

    /** 每个编码在租户内唯一，只能查指定回调订阅。此类型不包含密钥，不能作为接口响应。 */
    public record Server(Long tenantId, String code, String name, Long callbackId, String endpoint,
                         Integer timeoutSeconds) {
        /** 预置配置的 timeout-seconds 可选。 */
        @ConstructorBinding
        public Server {}

        /** 兼容原有未指定时限的预置服务。 */
        public Server(Long tenantId, String code, String name, Long callbackId, String endpoint) {
            this(tenantId, code, name, callbackId, endpoint, null);
        }

        /** 整轮仅使用一个时限。只对官方 GitHub HTTPS 地址放宽默认值，调整时限不影响身份指纹。 */
        int effectiveTimeoutSeconds() {
            if (timeoutSeconds != null) return Math.max(1, Math.min(McpDirectoryDtos.MAX_TIMEOUT_SECONDS, timeoutSeconds));
            return McpTools.github(URI.create(endpoint)) ? GITHUB_TIMEOUT_SECONDS : DEFAULT_TIMEOUT_SECONDS;
        }

        boolean valid() {
            if (!validTimeout(timeoutSeconds)) return false;
            if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,31}") || name == null || name.isBlank()
                    || name.length() > 64 || callbackId == null || callbackId < 1 || endpoint == null) return false;
            try {
                var uri = URI.create(endpoint);
                return "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                        && uri.getRawQuery() == null && uri.getRawFragment() == null
                        && uri.getPort() != 0 && uri.getPort() <= 65535 && uri.normalize().equals(uri);
            } catch (IllegalArgumentException invalid) {
                return false;
            }
        }

        /** 同编码改地址或更换回调后必须由租户重新启用。轮换令牌不改变绑定。 */
        String fingerprint() {
            var identity = tenantId + "|" + code + "|" + callbackId + "|" + endpoint;
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(identity.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    /** 同租户同编码重复登记时全部拒绝，避免配置顺序影响目标服务。 */
    List<Server> approved(long tenant) {
        if (!isEnabled() || servers == null) return List.of();
        var local = servers.stream().filter(Objects::nonNull).filter(s -> Long.valueOf(tenant).equals(s.tenantId())).toList();
        return local.stream().filter(Server::valid)
                .filter(s -> local.stream().filter(other -> s.code().equals(other.code())).count() == 1).toList();
    }

    /** 每次按租户和服务精确读取环境变量，不使用全局令牌，不做其他租户回退。 */
    String token(Server server) {
        var value = System.getenv("FORGE_MCP_TOKEN_" + server.tenantId() + "_" + server.code());
        return validToken(value) ? value : null;
    }

    static boolean validToken(String value) {
        return value != null && value.length() <= 4096 && value.matches("[A-Za-z0-9._~+/-]+=*");
    }
}
