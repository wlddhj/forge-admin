package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.AgentChatIssue;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Executor;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.concurrent.TimeUnit;

/**
 * 工具并行执行骨架：单 Agent toolsNode 与团队 expertToolsNode 各持 ~60 行同构代码
 * （提交→快照租户→执行→记录→emit），差异仅白名单校验与 agentCode 透传——
 * 收敛为单一执行器（评审修复第四批 §4.2）；调用方保留各自前置校验。
 *
 * @author forge-admin
 */
@Component
public class ToolParallelExecutor {

    private final Executor toolExecutor;
    private final Executor businessToolExecutor;
    private final ObjectMapper objectMapper;

    public ToolParallelExecutor(@Qualifier("toolExecutor") Executor toolExecutor,
                                @Qualifier("businessToolExecutor") Executor businessToolExecutor,
                                ObjectMapper objectMapper) {
        this.toolExecutor = toolExecutor;
        this.businessToolExecutor = businessToolExecutor;
        this.objectMapper = objectMapper;
    }

    /** 单条工具执行结果记录（与历史 TOOL_HISTORY 条目形态一致） */
    public record ToolRecord(String tool, Map<String, Object> args, Object result, String error, String status, long durationMs) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("tool", tool);
            m.put("args", args);
            if (result != null) {
                m.put("result", result);
            }
            if (error != null) {
                m.put("error", error);
            }
            m.put("status", status);
            return m;
        }
    }

    /** 检查点内的决策位置、专家范围和本轮人工批准状态。teamTask 仅用于团队展示，不参与授权和工具去重。 */
    public record Invocation(String graphThread, int step, List<String> allowedTools, Long agentId, boolean approved,
                             AgentEvents.TeamTask teamTask) {
        /** 非团队调用没有分派位置。 */
        public Invocation(String graphThread, int step, List<String> allowedTools, Long agentId, boolean approved) {
            this(graphThread, step, allowedTools, agentId, approved, null);
        }

        /** 独立 Agent 沿用本轮目录。 */
        public Invocation(String graphThread, int step, List<String> allowedTools) {
            this(graphThread, step, allowedTools, null, false);
        }
    }

    /**
     * 并行执行一组工具调用，返回结果记录（顺序与入参一致）。
     *
     * @param ctx          图上下文（emit 事件）
     * @param nodeLabel    事件节点名（tools / expert_tools）
     * @param calls        决策 calls 列表（Map: tool/args）
     * @param context      工具执行上下文（会话用户/系统）
     * @param agentCode    团队专家编码（单 Agent 传 null）
     * @param agentName    团队专家名（单 Agent 传 null）
     * @param seqAllocator 事件序号分配器（ctx::nextSeq）
     * @param truncate     结果截断函数（decisionJsonParser::truncate）
     * @param waitMinutes  整组等待上限（分钟；兜底防外部工具悬挂——调用方原 orTimeout 语义收编于此）
     */
    public List<Map<String, Object>> runParallel(AgentGraphContext ctx, String nodeLabel, List<?> calls,
                                                 ToolExecutionContext context, String agentCode, String agentName,
                                                 IntSupplier seqAllocator,
                                                 UnaryOperator<String> truncate,
                                                 long waitMinutes, Invocation invocation) {
        boolean business = ctx.getInvocationScope() != null;
        Executor executor = business ? businessToolExecutor : toolExecutor;
        List<FutureTask<ToolRecord>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < calls.size(); index++) {
                ctx.remainingBudget();
                FutureTask<ToolRecord> task = new FutureTask<>(toolCall(ctx, nodeLabel, calls.get(index), context,
                        agentCode, agentName, seqAllocator, truncate, business, invocation, index));
                futures.add(task);
                executor.execute(task);
            }

            // 旧入口从提交完毕后计时，业务入口始终使用运行自己的截止时间。
            long legacyDeadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(waitMinutes);
            List<Map<String, Object>> records = new ArrayList<>();
            for (FutureTask<ToolRecord> task : futures) {
                var remaining = ctx.remainingBudget();
                long localNanos = legacyDeadline - System.nanoTime();
                long nanos = remaining == null ? localNanos : Math.min(localNanos, remaining.toNanos());
                var record = task.get(nanos, TimeUnit.NANOSECONDS).toMap();
                if (agentCode != null) record.put("agentCode", agentCode);
                records.add(record);
            }
            return records;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new CompletionException(e);
        } finally {
            futures.stream().filter(task -> !task.isDone()).forEach(task -> task.cancel(true));
        }
    }

    /** 固定工具的身份快照，执行完成后还原工作线程的租户。 */
    private Callable<ToolRecord> toolCall(AgentGraphContext ctx, String nodeLabel, Object raw,
                                          ToolExecutionContext context, String agentCode, String agentName,
                                          IntSupplier seqAllocator, UnaryOperator<String> truncate, boolean business,
                                          Invocation invocation, int index) {
        Map<?, ?> call = (Map<?, ?>) raw;
        String toolName = String.valueOf(call.get("tool"));
        @SuppressWarnings("unchecked")
        Map<String, Object> args = call.get("args") == null
                ? Map.of() : (Map<String, Object>) call.get("args");
        int callSeq = seqAllocator.getAsInt();
        // 序号在提交前分配。同名并发调用独立更新，参数只交给执行器及检查点。
        Map<String, Object> extra = business || agentCode == null ? Map.of("seq", callSeq)
                : Map.of("seq", callSeq, "agentCode", agentCode, "agentName", agentName);
        // 子线程不继承 ThreadLocal 租户上下文，工具执行(SqlTenantRewriter 等)依赖它——提交前快照传递
        Long tenantSnapshot = business ? context.tenantId()
                : ctx.getTenantId() == null ? TenantContextHolder.getTenantId() : ctx.getTenantId();
        return () -> {
            Long previousTenant = TenantContextHolder.getTenantId();
            boolean previousIgnore = TenantContextHolder.isIgnore();
            if (business) {
                TenantContextHolder.setIgnore(false);
            }
            if (tenantSnapshot != null || business) {
                TenantContextHolder.setTenantId(tenantSnapshot);
            }
            try {
                ctx.remainingBudget();
                var registry = ctx.toolsFor(invocation.agentId());
                Supplier<ToolRecord> execute = () -> executeTool(ctx, registry, nodeLabel, toolName, args, context, truncate,
                        business, invocation, extra);
                var journal = ctx.getApprovalToolJournal();
                // 写入或复用凭据时发生的异常须中止恢复，不能降格成普通工具失败。
                return journal == null ? execute.get()
                        : journal.execute(invocation.graphThread(), invocation.step(), index, toolName, args, execute,
                                () -> registry.checkReplay(toolName, context));
            } finally {
                if (previousTenant == null) {
                    TenantContextHolder.clear();
                } else {
                    TenantContextHolder.setTenantId(previousTenant);
                }
                if (business) {
                    TenantContextHolder.setIgnore(previousIgnore);
                }
            }
        };
    }

    private ToolRecord executeTool(AgentGraphContext ctx, ToolRegistry registry, String node, String tool, Map<String, Object> args,
                                   ToolExecutionContext context, UnaryOperator<String> truncate, boolean business,
                                   Invocation invocation, Map<String, Object> callDetails) {
        var allowedTools = invocation.allowedTools();
        // 在工具线程内沿用分派时的快照，开始、阶段、结果以及归档使用同一归属。
        var card = !business && invocation.teamTask() != null
                ? invocation.teamTask().stamp(callDetails) : new LinkedHashMap<>(callDetails);
        // 只使用当前成员已获授权的本地目录。不能把模型提交的未知工具名当作卡片标题。
        if (!business && registry.isAllowed(tool, allowedTools)) {
            var registered = registry.get(tool);
            if (registered instanceof McpAgentTool external) {
                card.put("toolTitle", external.displayTitle());
                card.put("serviceCode", external.serviceCode());
            } else {
                card.put("toolTitle", registered.definition().title());
            }
        }
        ctx.emit(AgentEvents.Type.TOOL_CALL, node, tool, card);
        long started = System.currentTimeMillis();
        String result = null;
        String summary = null;
        String error = null;
        String failureCode = null;
        var details = new LinkedHashMap<>(card);
        // 团队来源按实际执行成员复核白名单。成员编号仅写入审计，普通进度投影不会带出。
        if (!business && registry.agentId() != null) details.put("agentId", registry.agentId());
        var risk = registry.risk(tool);
        if (risk != null) details.put("risk", risk.name());
        try {
            ctx.remainingBudget();
            if (!registry.isAllowed(tool, allowedTools)) {
                throw new BusinessException(403, allowedTools != null ? "工具不在该专家白名单内: " + tool : "工具未授权或不可用");
            }
            // 已提交到并行池的任务可能在排队时被取消。业务工具另有自己的按次资源校验。
            if (!business) ctx.checkModelAccess();
            // 审计保留策略、批准方式和原始风险，审批复用指纹不随事件返回。
            if (!business) {
                String mode = registry.approvalMode(registry.get(tool));
                details.put("approvalMode", mode);
                details.put("approved", invocation.approved());
            }
            // 每个回调只持有本次调用的序号和展示字段。只保存最后进入的阶段，完整诊断仍由 MCP 审计授权。
            Object raw = registry.execute(tool, args, context, invocation.approved(), ctx.getRunId(),
                    card.containsKey("serviceCode") ? phase -> {
                        details.put("phase", phase.name());
                        var progress = new LinkedHashMap<>(card);
                        progress.put("phase", phase.name());
                        ctx.emit(AgentEvents.Type.TOOL_PROGRESS, node, tool, progress);
                    } : null);
            if (business && !(raw instanceof AgentToolOutput)) {
                throw new IllegalStateException("业务工具需要返回结构化结果");
            }
            if (raw instanceof DocumentSearchTool.SearchResult found) {
                // 仅持久化结构化引用。不能截断 JSON，否则审批恢复时无法安全定位。
                result = AgentJson.write(found);
                summary = found.summary();
                details.put("matchCount", found.citations().size());
                details.put("citations", found.citations());
                details.put("agentId", registry.agentId());
            } else if (raw instanceof AgentToolOutput output) {
                // 聊天与业务工具共享结构化输出，工具步骤事件只保存指定摘要。
                result = truncate.apply(objectMapper.writeValueAsString(output.modelData()));
                summary = truncate.apply(output.summary());
                if (business) {
                    ctx.observeToolResult(((Number) callDetails.get("seq")).intValue(), tool, output.value());
                }
            } else {
                // 仅统计本地工具实际返回的行数或文本长度，不向卡片传递 SQL、行数据、网址或网页内容。
                if ("sql_query".equals(tool) && raw instanceof Map<?, ?> query && query.get("rows") instanceof List<?> rows) {
                    details.put("rowCount", rows.size());
                } else if ("http_fetch".equals(tool) && raw instanceof String text) {
                    details.put("textLength", text.codePointCount(0, text.length()));
                }
                result = truncate.apply(String.valueOf(raw));
                summary = result;
            }
        } catch (Exception failed) {
            ctx.remainingBudget();
            failureCode = AgentChatIssue.classify(failed, true);
            error = business ? "工具执行失败" : DocumentSearchTool.CODE.equals(tool) ? DocumentSearchTool.MISSING
                    : String.valueOf(failed.getMessage());
        }
        long duration = System.currentTimeMillis() - started;
        String status = error == null ? "SUCCESS" : "FAILED";
        if (failureCode != null) details.put("failureCode", failureCode);
        details.put("durationMs", duration);
        details.put("status", status);
        details.put(error == null ? "output" : "error", error == null ? summary : error);
        ctx.emit(AgentEvents.Type.TOOL_RESULT, node, tool, details);
        return new ToolRecord(tool, args, error == null ? result : null, error, status, duration);
    }
}
