package com.forge.modules.ai.agent.graph;

import com.forge.modules.ai.agent.AgentEvents;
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

    /** 检查点内的决策位置，团队可附本专家的工具白名单。 */
    public record Invocation(String graphThread, int step, List<String> allowedTools) {}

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
        Map<String, Object> extra = business ? Map.of("seq", callSeq) : agentCode == null
                ? Map.of("seq", callSeq, "args", args)
                : Map.of("seq", callSeq, "args", args, "agentCode", agentCode, "agentName", agentName);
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
                Supplier<ToolRecord> execute = () -> executeTool(ctx, nodeLabel, toolName, args, context, truncate,
                        business, invocation.allowedTools(), extra);
                var journal = ctx.getApprovalToolJournal();
                // 写入或复用凭据时发生的异常须中止恢复，不能降格成普通工具失败。
                return journal == null ? execute.get()
                        : journal.execute(invocation.graphThread(), invocation.step(), index, toolName, args, execute);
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

    private ToolRecord executeTool(AgentGraphContext ctx, String node, String tool, Map<String, Object> args,
                                   ToolExecutionContext context, UnaryOperator<String> truncate, boolean business,
                                   List<String> allowedTools, Map<String, Object> callDetails) {
        ctx.emit(AgentEvents.Type.TOOL_CALL, node, tool, callDetails);
        long started = System.currentTimeMillis();
        String result = null;
        String summary = null;
        String error = null;
        try {
            ctx.remainingBudget();
            if (allowedTools != null && !ctx.getToolRegistry().isAllowed(tool, allowedTools)) {
                throw new IllegalStateException("工具不在该专家白名单内: " + tool);
            }
            Object raw = ctx.getToolRegistry().execute(tool, args, context);
            if (business && !(raw instanceof AgentToolOutput)) {
                throw new IllegalStateException("业务工具需要返回结构化结果");
            }
            if (raw instanceof AgentToolOutput output) {
                // 聊天与业务工具共享结构化输出，工具步骤事件只保存指定摘要。
                result = truncate.apply(objectMapper.writeValueAsString(output.modelData()));
                summary = truncate.apply(output.summary());
                if (business) {
                    ctx.observeToolResult(((Number) callDetails.get("seq")).intValue(), tool, output.value());
                }
            } else {
                result = truncate.apply(String.valueOf(raw));
                summary = result;
            }
        } catch (Exception failed) {
            ctx.remainingBudget();
            error = business ? "工具执行失败" : String.valueOf(failed.getMessage());
        }
        long duration = System.currentTimeMillis() - started;
        String status = error == null ? "SUCCESS" : "FAILED";
        var details = new LinkedHashMap<>(callDetails);
        details.remove("args");
        details.put("durationMs", duration);
        details.put("status", status);
        details.put(error == null ? "output" : "error", error == null ? summary : error);
        ctx.emit(AgentEvents.Type.TOOL_RESULT, node, tool, details);
        return new ToolRecord(tool, args, error == null ? result : null, error, status, duration);
    }
}
