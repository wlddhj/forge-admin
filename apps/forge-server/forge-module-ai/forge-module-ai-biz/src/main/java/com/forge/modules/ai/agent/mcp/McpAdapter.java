package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Form;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * 在线 MCP 的本地适配规则。默认仅支持通用查询，不绑定仓库、不开启首次或免审批。
 * 适配器无状态，不能持有令牌、租户或上次请求数据。权限、配额、审计和网络限制由调用方统一执行。
 */
class McpAdapter {
    /** 仅向管理端提供本地适配标识，客户端不能指定适配器。 */
    String id() { return "generic"; }

    int defaultTimeoutSeconds() { return McpProperties.DEFAULT_TIMEOUT_SECONDS; }
    int maxResponseBytes() { return McpTransport.MAX_BYTES; }
    Map<String, String> requestHeaders() { return Map.of(); }

    /** 专用工具名称同时从通用查询中移除，避免同名服务冒充已适配的能力。 */
    Map<String, String> tools() { return Map.of(); }

    String title(String name) { return "其他工具"; }

    /** 空值表示名称符合本地查询规范，仍须通过只读声明、参数和授权校验。 */
    String rejection(String name) {
        if (!name.matches("(get|list|read|search|query|lookup|find)_[a-z0-9_]{1,42}")
                || name.matches(".*_(delete|write|create|update|execute|run|remove|send|push|token|secret|password)(_|$).*")
                || McpAdapters.reserved(name)) return "不在支持的只读查询范围";
        return null;
    }

    /** 表单只保存本地收窄的结构。旧版快照标记仅用于一致性校验，不能用于选择适配器。 */
    Form form(String name, JsonNode schema) {
        return new Form(false, McpArguments.compile(schema), null, null);
    }

    /** 重新核对快照，拒绝将其他适配器的工具按普通查询处理。 */
    boolean accepts(Tool tool) {
        return tool != null && tool.allowed() && tool.form() != null && tool.form().unscoped()
                && rejection(tool.name()) == null;
    }

    /** 受限仓库工具须主动实现仓库校验和绑定。其他工具没有仓库范围。 */
    boolean repositoryRead(Tool tool) { return false; }
    String repository(String value) { return null; }

    /** 只有明确实现公开性核验的仓库工具才有资格开放免审批。 */
    boolean supportsPublicRead(Tool tool) { return false; }
    /** 明确允许接收服务令牌的核验域名，空值表示只能匿名核验。 */
    String verificationHost() { return null; }

    Verification verification(String repository) { throw new McpFailure(McpFailure.Reason.DENIED); }

    /**
     * 核验地址与识别规则由本地适配器构造。credentialHost 是允许接收服务令牌的固定域名，
     * 默认只准匿名。目标不保存令牌，也不从远端声明、登记地址或仓库输入推断凭据接收方。
     */
    record Verification(URI uri, String accept, ToLongFunction<JsonNode> identify, String credentialHost) {
        Verification(URI uri, String accept, ToLongFunction<JsonNode> identify) {
            this(uri, accept, identify, null);
        }

        Verification {
            if (uri == null || !McpEndpoint.valid(uri.toString())
                    || credentialHost != null && !credentialHost.equals(uri.getHost())) {
                throw new McpFailure(McpFailure.Reason.DENIED);
            }
        }
    }

    /** 调用方已校验快照中的字段规则。按当前工具复核业务约束，只能从已授权表单补充绑定范围。 */
    void inject(Tool tool, Map<String, Object> arguments) {}

    /** 仅用于进一步收窄输出字段。通用脱敏与长度限制始终生效。 */
    boolean includesResultField(String key) { return true; }

    /** 所有服务的响应都需清理已识别的凭据格式，不能依赖响应来自哪家服务。 */
    String redact(String text) { return text; }

    /** 仅允许本地编写的调用说明，不能转发远端工具描述。 */
    String guidance(String name) { return ""; }

    /** 来源只可使用本地标题、已绑定的资源名和经校验的编号，不能直接拼接用户文本。 */
    String source(Tool tool, String title, Map<String, Object> args) { return title; }
}
