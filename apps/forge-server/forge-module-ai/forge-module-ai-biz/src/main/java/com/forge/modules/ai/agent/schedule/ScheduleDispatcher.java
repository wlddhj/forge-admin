package com.forge.modules.ai.agent.schedule;

import com.forge.common.utils.UserContext;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.schedule.ScheduleSource.Route;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/** 统一轮询和有界分发。队列以数据库为准，本机集合只防止池内重复排队，不用于跨节点互斥。 */
@Slf4j
@Component
public class ScheduleDispatcher {
    private record Work(ScheduleSource source, Route route) {}

    private final List<ScheduleSource> sources;
    private final Executor executor;
    private final Set<Work> submitted = ConcurrentHashMap.newKeySet();
    private int first;

    public ScheduleDispatcher(List<ScheduleSource> sources, @Qualifier("agentTaskExecutor") Executor executor) {
        this.sources = List.copyOf(sources);
        this.executor = executor;
    }

    /** 轮换首个来源，交替投递。池满后保留数据库中的排队状态，下一轮继续。 */
    @Scheduled(fixedDelayString = "${forge.ai.agent.schedule-poll-ms:${forge.ai.agent.bot-poll-ms:5000}}", initialDelay = 15000)
    public void poll() {
        var pending = new ArrayDeque<ArrayDeque<Work>>();
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get((first + i) % sources.size());
            try {
                source.registerDue();
                var batch = new ArrayDeque<Work>();
                for (var route : source.pending()) {
                    var work = new Work(source, route);
                    // 超时核对只执行短事务。即便所有模型线程都被占用，调度线程也能释放过期尝试。
                    if (route.expiryOnly()) execute(work);
                    else batch.add(work);
                }
                if (!batch.isEmpty()) pending.add(batch);
            } catch (RuntimeException failure) {
                log.warn("扫描调度来源失败 source={} type={}", source.getClass().getSimpleName(), failure.getClass().getSimpleName());
            }
        }
        if (!sources.isEmpty()) first = (first + 1) % sources.size();
        while (!pending.isEmpty()) {
            var batch = pending.remove();
            var work = batch.remove();
            if (!batch.isEmpty()) pending.add(batch);
            if (!submitted.add(work)) continue;
            try {
                executor.execute(() -> execute(work));
            } catch (RejectedExecutionException busy) {
                submitted.remove(work);
                break;
            }
        }
    }

    private void execute(Work work) {
        try {
            isolated(work.route.tenantId(), () -> {
                work.source.process(work.route);
                return null;
            });
        } catch (RuntimeException failure) {
            log.warn("执行领取或收尾异常 source={} id={} type={}", work.source.getClass().getSimpleName(),
                    work.route.executionId(), failure.getClass().getSimpleName());
        } finally {
            if (!work.route.expiryOnly()) submitted.remove(work);
        }
    }

    /** 同步兼容入口与工作池共用隔离边界。禁止把 HTTP 登录人或 Quartz 全局权限传给 Agent。 */
    public static <T> T isolated(long tenant, Supplier<T> action) {
        if (tenant <= 0) throw new IllegalArgumentException("任务缺少业务租户");
        var user = UserContext.get();
        var security = SecurityContextHolder.getContext();
        UserContext.clear();
        SecurityContextHolder.setContext(SecurityContextHolder.createEmptyContext());
        try {
            return AgentApprovalQueue.withTenant(tenant, action);
        } finally {
            if (user == null) UserContext.clear();
            else UserContext.set(user);
            SecurityContextHolder.setContext(security);
        }
    }
}
