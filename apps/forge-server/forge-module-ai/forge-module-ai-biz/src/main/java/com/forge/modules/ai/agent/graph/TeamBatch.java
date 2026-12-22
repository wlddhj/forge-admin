package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.TeamTaskPlan;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static com.forge.modules.ai.agent.graph.SupervisorTeamGraph.asLong;

/**
 * 一次主管分派内的依赖调度。固定原始队列位置，只有调度线程修改就绪和完成集合。
 * 线程池只接收可执行的分派，等待输入或人工审批的任务不占用并行名额。
 */
final class TeamBatch {
    static final String DEPENDENCIES = "dependsOn";

    /** 正常、降级和失败均有报告。等待审批只返回中断明细，不能据此释放下游。 */
    record Result(Map<String, Object> report, String interruptDetail) {
        boolean interrupted() {
            return interruptDetail != null;
        }
    }

    /** 下标从 0 开始。传入的同批报告只含祖先分派，按原队列排列，禁止修改或直接拼入提示词。 */
    @FunctionalInterface
    interface Job {
        Result run(int index, List<Map<String, Object>> completed);
    }

    private record Finished(int index, Result result) {}

    private TeamBatch() {}

    /** 只由已校验的团队约定产生依赖，按来源顺序保留同一成员的所有分派。对外编号从 1 开始。 */
    static List<Integer> dependencies(TeamTaskPlan plan, List<? extends Map<?, ?>> queue, int index) {
        var rule = plan.rule(asLong(queue.get(index).get("agentId")));
        var slots = new ArrayList<Integer>();
        for (long source : rule.inputAgentIds()) {
            for (int i = 0; i < queue.size(); i++) {
                if (Long.valueOf(source).equals(asLong(queue.get(i).get("agentId")))) slots.add(i + 1);
            }
        }
        return List.copyOf(slots);
    }

    /** 旧队列没有依赖字段，恢复仍沿用原先的轮次隔离。新队列必须完整匹配，不能在恢复时另行分派。 */
    static List<List<Integer>> verify(TeamTaskPlan plan, List<? extends Map<?, ?>> queue) {
        if (queue.stream().noneMatch(row -> row.containsKey(DEPENDENCIES))) {
            return Collections.nCopies(queue.size(), List.of());
        }
        if (queue.size() > TeamTaskPlan.BATCH_LIMIT) throw new BusinessException("团队分派数量超限");
        var edges = new ArrayList<List<Integer>>();
        for (int i = 0; i < queue.size(); i++) {
            var expected = dependencies(plan, queue, i);
            if (!expected.equals(queue.get(i).get(DEPENDENCIES)) || !Integer.valueOf(i + 1).equals(queue.get(i).get("assignment"))) {
                throw new BusinessException(403, "团队分派依赖已变更，请重新发起运行");
            }
            edges.add(expected);
        }
        return edges;
    }

    /**
     * 任一成员完成就立即检查哪些依赖已满足。失败报告也会交给交接校验，以阻断整条依赖链。
     * 返回列表保持原队列顺序，空位仅表示仍有上游在等待审批。整个批次共用一个等待时限。
     */
    static List<Result> run(List<List<Integer>> edges, int parallelism, Executor executor, Duration budget, Job job) {
        var completions = new ExecutorCompletionService<Finished>(executor);
        var results = new ArrayList<Result>(Collections.nCopies(edges.size(), null));
        var submitted = new boolean[edges.size()];
        var running = new HashSet<Future<Finished>>();
        int limit = Math.max(1, parallelism);
        long deadline = System.nanoTime() + budget.toNanos();
        try {
            while (true) {
                for (int i = 0; i < edges.size() && running.size() < limit; i++) {
                    if (submitted[i] || !ready(edges.get(i), results)) continue;
                    if (deadline - System.nanoTime() <= 0) throw new TimeoutException();
                    int index = i;
                    var snapshot = inputs(edges, i, results);
                    submitted[i] = true;
                    running.add(completions.submit(() -> new Finished(index, job.run(index, snapshot))));
                }
                if (running.isEmpty()) {
                    if (results.contains(null) && results.stream().noneMatch(r -> r != null && r.interrupted())) {
                        throw new BusinessException("团队分派依赖无法满足");
                    }
                    return results;
                }
                var future = completions.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (future == null) throw new TimeoutException();
                // 只取完成队列中已经结束的子图，不能按分派顺序阻塞等待慢成员。
                var completed = future.get();
                results.set(completed.index(), completed.result());
                running.remove(future);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompletionException(interrupted);
        } catch (ExecutionException error) {
            throw new CompletionException(error.getCause());
        } catch (TimeoutException timeout) {
            throw new BusinessException(504, "Agent 专家等待超时");
        } finally {
            // 超时、调度中断或恢复租约失效时停止排队和可中断的执行，不继续放行新的依赖。
            running.forEach(future -> future.cancel(true));
        }
    }

    /** 只保留校验直接交付和多级授权所需的上游。无关分支即使更早完成也不进入接收方快照。 */
    private static List<Map<String, Object>> inputs(List<List<Integer>> edges, int index, List<Result> results) {
        if (edges.get(index).isEmpty()) return List.of();
        var ancestors = new HashSet<Integer>();
        collect(edges, index, ancestors);
        return ancestors.stream().sorted().map(slot -> results.get(slot - 1).report()).toList();
    }

    private static void collect(List<List<Integer>> edges, int index, Set<Integer> ancestors) {
        for (int slot : edges.get(index)) {
            if (ancestors.add(slot)) collect(edges, slot - 1, ancestors);
        }
    }

    private static boolean ready(List<Integer> slots, List<Result> results) {
        for (var slot : slots) {
            var result = results.get(slot - 1);
            if (result == null || result.interrupted()) return false;
        }
        return true;
    }
}
