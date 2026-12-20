package com.forge.modules.ai.agent.mcp;

import com.forge.common.exception.BusinessException;
import com.forge.common.response.PageResult;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.assistant.AssistantAccess;
import com.forge.modules.ai.agent.skill.TenantSkillScope;
import com.forge.modules.ai.agent.tools.ToolApprovals;
import com.forge.modules.ai.dto.agent.McpCallDtos.Detail;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.agent.McpCallDtos.Query;
import com.forge.modules.ai.dto.agent.McpCallDtos.RunLink;
import com.forge.modules.ai.dto.agent.McpCallDtos.Step;
import com.forge.modules.ai.dto.agent.McpCallDtos.Stored;
import com.forge.modules.ai.dto.agent.McpCallDtos.Trace;
import com.forge.modules.ai.dto.agent.McpDirectoryDtos.Tool;
import com.forge.modules.ai.dto.agent.McpDtos.Call;
import com.forge.modules.ai.mapper.AiMcpMapper;
import com.forge.modules.ai.mapper.AiMcpServiceMapper;
import com.forge.modules.ai.service.AiPersonalAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

/** 租户内的 MCP 调用历史。只读本地审计，服务删除、停用或令牌失效也能诊断历史请求。 */
@Service
@RequiredArgsConstructor
public class McpCallHistory {
    private static final Set<String> MODES = Set.of(ToolApprovals.ALWAYS, ToolApprovals.FIRST,
            ToolApprovals.NONE, ToolApprovals.REQUIRED);
    private static final DateTimeFormatter RETRY_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Shanghai"));
    private final TenantProperties tenants;
    private final AiMcpMapper mapper;
    private final AiMcpServiceMapper services;

    /** 运行筛选额外核验运行归属，防止通过空列表或条数探测其他人的运行。 */
    public PageResult<Call> page(Query query) {
        long tenant = tenant();
        if (query.runId() != null && readable(tenant, query.runId()) == null) {
            throw new BusinessException(404, "运行记录不存在");
        }
        if (query.startTime() != null && query.endTime() != null && query.startTime().isAfter(query.endTime())) {
            throw new BusinessException(400, "开始时间不能晚于结束时间");
        }
        long page = query.pageNum();
        long size = query.pageSize();
        long offset = (page - 1) * size;
        long total = mapper.countCalls(tenant, query);
        return PageResult.of(offset >= total ? List.of() : mapper.calls(tenant, query, offset), total, page, size);
    }

    /** 仅授权调用人可以沿关联进入个人运行，前端打开详情时运行接口仍会再次鉴权。 */
    public Detail detail(long id) {
        long tenant = tenant();
        var row = mapper.call(tenant, id);
        if (row == null) throw new BusinessException(404, "调用记录不存在");
        var run = "MCP_AGENT".equals(row.toolCode()) ? readable(tenant, row.runId()) : null;
        String linked = run == null ? null : row.runId().toString();
        String agent = run == null ? null : run.agentName();
        var trace = read(row.traceJson());
        var call = row.summary();
        if (trace == null) {
            return new Detail(call, linked, agent, null, null, null, null, null,
                    null, null, List.of(), advice(call.resultCode(), null));
        }
        var steps = trace.spans().stream().map(span -> new Step(span.phase().title, span.elapsedMs())).toList();
        var tool = boundTool(tenant, row, trace.binding());
        return new Detail(call, linked, agent, tool == null ? null : tool.title(),
                tool == null ? null : tool.form().repository(), trace.approvalMode(), trace.approved(), trace.authenticated(),
                trace.attempted(), trace.responded(), steps, advice(call.resultCode(), trace));
    }

    private long tenant() {
        if (!AssistantAccess.has("ai:mcp:query")) throw new BusinessException(403, "无权查询 MCP 调用");
        return TenantSkillScope.checkUser(tenants);
    }

    private RunLink readable(long tenant, Long runId) {
        if (runId == null || !AssistantAccess.has("ai:agent:query")) return null;
        var run = mapper.conversation(tenant, runId);
        return run != null && AiPersonalAccess.canAccess(run.userId()) ? run : null;
    }

    // 当前目录和审计共用查询权限。撤权、换仓或同名服务重建会改变工具标识，不能将新仓库标给旧记录。
    private Tool boundTool(long tenant, Stored row, String binding) {
        if (binding == null || row.remoteTool() == null || row.serviceCode() == null) return null;
        var service = services.byCode(tenant, row.serviceCode());
        if (service == null || !service.code().equals(row.serviceCode())) return null;
        try {
            var tool = McpDirectory.authorized(service, row.remoteTool());
            return tool != null && tool.form() != null && binding.equals(tool.form().agentCode()) ? tool : null;
        } catch (JacksonException incompatible) {
            return null;
        }
    }

    // 旧记录、缺少终态或不兼容的快照只显示最小审计，禁止透传原始 JSON 或据此判断是否已外发。
    private static Trace read(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            var trace = AgentJson.readCommand(json, Trace.class);
            if (trace == null || trace.spans() == null || trace.spans().isEmpty()
                    || trace.spans().stream().anyMatch(s -> s == null || s.phase() == null || s.elapsedMs() < 0)
                    || trace.approvalMode() != null && !MODES.contains(trace.approvalMode())
                    || trace.responded() && !trace.attempted()
                    || trace.retryAt() != null && (trace.retryAt() < 0 || trace.retryAt() > 9_999_999_999L)) return null;
            return trace;
        } catch (JacksonException invalid) {
            return null;
        }
    }

    private static String advice(String result, Trace trace) {
        var last = trace == null ? null : trace.spans().getLast().phase();
        boolean verification = last == Phase.VERIFY || last == Phase.REVERIFY;
        String reason = switch (result) {
            case "SUCCESS" -> null;
            case "PENDING" -> "尚未收到结束记录，可能正在执行或节点已中断。请刷新后核对，避免重复提交。";
            case "NOT_FOUND" -> "没有匹配的处理回执，请核对接收方记录和投递指纹。";
            case "DENIED" -> verification ? "无法确认仓库仍公开且编号一致，请核对仓库和免审批授权。"
                    : "请核对调用人的权限、Agent 白名单和服务授权是否发生变化。";
            case "DISABLED" -> "请核对接入开关、当前服务登记和绑定版本。";
            case "CREDENTIAL" -> verification ? "请检查核验令牌的有效期和仓库元数据读取权限。"
                    : "请检查服务凭据的有效期与只读授权。";
            case "ADDRESS" -> "网络地址检查未通过，请检查后端 DNS 和代理的 Fake-IP 排除规则。";
            case "TIMEOUT" -> verification ? "请检查核验服务连通性和整轮剩余时限。调高整轮时限不会提高单次核验上限。"
                    : "请核对超时阶段、服务响应速度与整轮时限。";
            case "LIMITED" -> (verification ? "仓库核验已限流。" : last == Phase.PREPARE
                    ? "本租户共享调用额度已用尽。" : "查询已限流。")
                    + (trace == null || trace.retryAt() == null ? "请等待额度恢复后再试。"
                    : "建议北京时间 " + RETRY_TIME.format(Instant.ofEpochSecond(trace.retryAt())) + " 后重试。");
            case "REMOTE_ERROR" -> "远端工具未完成查询，请核对参数、资源范围及读取权限。";
            case "TOO_LARGE" -> "响应超过大小限制，请缩小查询范围或减少每页条数。";
            case "INVALID" -> verification ? "无法识别仓库核验响应，请检查核验服务。"
                    : "请重新测试连接，核对工具声明和响应格式。";
            default -> "请检查所在阶段的网络连接和服务可用性。";
        };
        return reason != null && (last == Phase.RECHECK || last == Phase.REVERIFY || last == Phase.DELIVER_CHECK)
                ? "返回后复核失败，结果已丢弃。" + reason : reason;
    }
}
