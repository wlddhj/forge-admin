package com.forge.modules.ai.agent.graph;

import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.kernel.AgentGraphContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import tools.jackson.databind.ObjectMapper;
import com.forge.modules.ai.agent.kernel.AgentGraphState;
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
                                                 long waitMinutes) {
        boolean business = ctx.getInvocationScope() != null;
        Executor executor = business ? businessToolExecutor : toolExecutor;
        List<FutureTask<ToolRecord>> futures = new ArrayList<>();
        try {
            for (Object raw : calls) {
                ctx.remainingBudget();
                FutureTask<ToolRecord> task = new FutureTask<>(toolCall(ctx, nodeLabel, raw, context,
                        agentCode, agentName, seqAllocator, truncate, business));
                futures.add(task);
                executor.execute(task);
            }

            // 旧入口从提交完毕后计时，业务入口始终使用运行自己的截止时间。
            long legacyDeadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(waitMinutes);
            List<Map<String, Object>> records = new ArrayList<>();
            for (FutureTask<ToolRecord> task : futures) {
                var remaining = ctx.remainingBudget();
                long nanos = remaining == null ? legacyDeadline - System.nanoTime() : remaining.toNanos();
                records.add(task.get(nanos, TimeUnit.NANOSECONDS).toMap());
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
                                          IntSupplier seqAllocator, UnaryOperator<String> truncate, boolean business) {
        Map<?, ?> call = (Map<?, ?>) raw;
        String toolName = String.valueOf(call.get("tool"));
        @SuppressWarnings("unchecked")
        Map<String, Object> args = call.get("args") == null
                ? Map.of() : (Map<String, Object>) call.get("args");
        int callSeq = seqAllocator.getAsInt();
        Map<String, Object> extra = business ? Map.of("seq", callSeq) : agentCode == null
                ? Map.of("seq", callSeq, "args", args)
                : Map.of("seq", callSeq, "args", args, "agentCode", agentCode, "agentName", agentName);
        ctx.emit(AgentEvents.Type.TOOL_CALL, nodeLabel, toolName, extra);
        // 子线程不继承 ThreadLocal 租户上下文，工具执行(SqlTenantRewriter 等)依赖它——提交前快照传递
        Long tenantSnapshot = business ? context.tenantId() : TenantContextHolder.getTenantId();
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
                long toolStart = System.currentTimeMillis();
                try {
                    ctx.remainingBudget();
                    Object result = ctx.getToolRegistry().execute(toolName, args, context);
                    String truncated;
                    String summary;
                    if (business) {
                        if (!(result instanceof AgentToolOutput output)) {
                            throw new IllegalStateException("业务工具需要返回结构化结果");
                        }
                        truncated = truncate.apply(objectMapper.writeValueAsString(output.modelData()));
                        summary = truncate.apply(output.summary());
                        ctx.observeToolResult(callSeq, toolName, output.value());
                    } else {
                        truncated = truncate.apply(String.valueOf(result));
                        summary = truncated;
                    }
                    ctx.emit(AgentEvents.Type.TOOL_RESULT, nodeLabel, toolName, Map.of(
                            "seq", callSeq, "status", "SUCCESS", "output", summary,
                            "durationMs", System.currentTimeMillis() - toolStart));
                    return new ToolRecord(toolName, args, truncated, null, "SUCCESS",
                            System.currentTimeMillis() - toolStart);
                } catch (Exception e) {
                    ctx.remainingBudget();
                    String error = business ? "工具执行失败" : String.valueOf(e.getMessage());
                    ctx.emit(AgentEvents.Type.TOOL_RESULT, nodeLabel, toolName, Map.of(
                            "seq", callSeq, "status", "FAILED", "error", error,
                            "durationMs", System.currentTimeMillis() - toolStart));
                    return new ToolRecord(toolName, args, null, error, "FAILED",
                            System.currentTimeMillis() - toolStart);
                }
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
}
