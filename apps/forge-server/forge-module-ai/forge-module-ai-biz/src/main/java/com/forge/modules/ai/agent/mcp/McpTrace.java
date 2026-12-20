package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.dto.agent.McpCallDtos.Origin;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.dto.agent.McpCallDtos.Span;
import com.forge.modules.ai.dto.agent.McpCallDtos.Trace;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 一次同步 MCP 请求的本地计时器。仅在执行线程的审计区间生效，不跨线程传递鉴权信息。
 * 并行工具各有独立区间，独立授权核验、演示和未审计的协议测试不产生追踪。
 */
final class McpTrace implements AutoCloseable {
    private static final ThreadLocal<McpTrace> CURRENT = new ThreadLocal<>();
    private final McpTrace previous = CURRENT.get();
    private final List<Span> spans = new ArrayList<>();
    private final long start = System.nanoTime();
    private Phase phase = Phase.PREPARE;
    private int offset;
    private boolean attempted;
    private boolean responded;
    private Boolean authenticated;
    private Long retryAt;
    private String binding;
    private Consumer<Phase> progress;

    McpTrace() {
        CURRENT.set(this);
    }

    /** 仅当前同步工具调用绑定展示回调，既不共享并行任务的订阅，也不传递审计内容。 */
    static void observe(Consumer<Phase> progress) {
        var trace = CURRENT.get();
        if (trace != null) trace.progress = progress;
    }

    /** 阶段转换只记录枚举，分页发现合并计时。使用同一单调时钟避免逐段取整导致总时长不符。 */
    static void enter(Phase next) {
        var trace = CURRENT.get();
        if (trace != null && next != trace.phase) {
            trace.finishPhase(trace.elapsed());
            trace.phase = next;
            // 只通知用户可感知的阶段。推送中断不能影响原请求的鉴权、超时或审计结果。
            if (trace.progress != null && switch (next) {
                case INIT, LIST, VERIFY, CALL, RESULT, REVERIFY -> true;
                default -> false;
            }) {
                try {
                    trace.progress.accept(next);
                } catch (RuntimeException disconnected) {
                    trace.progress = null;
                }
            }
        }
    }

    /** 仅在业务 tools/call 实际进入 HTTP 执行或收到响应头时设置，握手与仓库核验不计入。 */
    static void dispatch(boolean received) {
        var trace = CURRENT.get();
        if (trace != null) {
            trace.attempted = true;
            trace.responded = received;
        }
    }

    /** 仅记录实际进入的核验方式，不取当前服务设置回填历史。 */
    static void verify(boolean after, boolean authenticated) {
        enter(after ? Phase.REVERIFY : Phase.VERIFY);
        var trace = CURRENT.get();
        if (trace != null) trace.authenticated = authenticated;
    }

    /** 只保留已授权工具的本地标识，仓库路径和服务地址不进入审计。 */
    static void bind(String code) {
        var trace = CURRENT.get();
        if (trace != null) trace.binding = code;
    }

    void limitedUntil(Long seconds) { retryAt = seconds; }

    int elapsed() {
        return (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private void finishPhase(int end) {
        spans.add(new Span(phase, end - offset));
        offset = end;
    }

    /** 与调用终态在同一条 CAS 中保存，不增加网络期间的数据库写入。 */
    String snapshot(Origin origin, int elapsed) {
        finishPhase(elapsed);
        return AgentJson.write(new Trace(spans, attempted, responded, origin == null ? null : origin.approvalMode(),
                origin == null ? null : origin.approved(), authenticated, retryAt, binding));
    }

    /** 执行器线程会复用，异常和审计写入失败也必须恢复外层计时器。 */
    @Override public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
