package com.forge.modules.ai.agent.graph;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 并发顺序使用闩锁核验，避免按单次运行耗时推断是否并行。 */
class TeamBatchTest {
    private static final Duration BUDGET = Duration.ofSeconds(8);

    private static TeamBatch.Result report(int index) {
        return new TeamBatch.Result(Map.of("assignment", index + 1), null);
    }

    @Test
    void slowSiblingCannotDelayReadyBranchAndPeakIsBounded() {
        // 1 等 3，4 等 1，2 故意等到 4 启动才结束。按提交顺序等待或等待整层都会超时。
        List<List<Integer>> edges = List.of(List.of(3), List.of(), List.of(), List.of(1), List.of());
        var roots = new CountDownLatch(2);
        var leaf = new CountDownLatch(1);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(5)) {
            var results = TeamBatch.run(edges, 2, executor, BUDGET, (index, inputs) -> {
                peak.accumulateAndGet(active.incrementAndGet(), Math::max);
                try {
                    if (index == 1 || index == 2) {
                        roots.countDown();
                        assertTrue(roots.await(4, TimeUnit.SECONDS));
                    }
                    if (index == 1) assertTrue(leaf.await(4, TimeUnit.SECONDS));
                    if (index == 0) assertEquals(List.of(report(2).report()), inputs);
                    if (index == 3) {
                        assertEquals(List.of(report(0).report(), report(2).report()), inputs);
                        leaf.countDown();
                    }
                    return report(index);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                } finally {
                    active.decrementAndGet();
                }
            });
            assertEquals(2, peak.get());
            assertEquals(List.of(report(0), report(1), report(2), report(3), report(4)), results);
        }
    }

    @Test
    void suspendedBranchDoesNotOccupyTheOnlySlotOrExposeUnrelatedReports() {
        List<List<Integer>> edges = List.of(List.of(), List.of(1), List.of(2), List.of(), List.of(4));
        var starts = new ArrayList<Integer>();
        var results = TeamBatch.run(edges, 1, Runnable::run, BUDGET, (index, inputs) -> {
            starts.add(index);
            if (index == 0) return new TeamBatch.Result(null, "待审批");
            if (index == 4) assertEquals(List.of(report(3).report()), inputs);
            return report(index);
        });
        assertEquals(List.of(0, 3, 4), starts);
        assertNull(results.get(1));
        assertNull(results.get(2));
        assertEquals(report(4), results.get(4));
    }

    @Test
    void allSameMemberAssignmentsAreRequiredAndCannotBeReplacedDuringResume() {
        var plan = new TeamTaskPlan(List.of(new TeamTaskRule(1L, "汇总", List.of(2L)),
                new TeamTaskRule(2L, "统计", List.of())));
        var legacy = List.of(Map.of("agentId", 1), Map.of("agentId", 2), Map.of("agentId", 2));
        assertEquals(List.of(2, 3), TeamBatch.dependencies(plan, legacy, 0));
        assertEquals(List.of(List.of(), List.of(), List.of()), TeamBatch.verify(plan, legacy));
        var changed = List.of(Map.of("agentId", 1, "assignment", 1, "dependsOn", List.of(2)),
                Map.of("agentId", 2, "assignment", 2, "dependsOn", List.of()),
                Map.of("agentId", 2, "assignment", 3, "dependsOn", List.of()));
        assertEquals(403, assertThrows(BusinessException.class, () -> TeamBatch.verify(plan, changed)).getCode());
    }

    @Test
    void fatalRecoveryFailureCancelsWorkersAndDoesNotStartAnotherAssignment() throws InterruptedException {
        var active = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var starts = new AtomicInteger();
        var failure = new IllegalStateException("恢复凭据失效");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var error = assertThrows(CompletionException.class, () ->
                    TeamBatch.run(List.of(List.of(), List.of(), List.of(1), List.of()), 2, executor, BUDGET, (i, inputs) -> {
                        starts.incrementAndGet();
                        try {
                            if (i == 0) {
                                active.countDown();
                                cancelled.await(4, TimeUnit.SECONDS);
                            } else {
                                assertTrue(active.await(4, TimeUnit.SECONDS));
                                throw failure;
                            }
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            cancelled.countDown();
                        }
                        return report(i);
                    }));
            assertEquals(failure, error.getCause());
            assertTrue(cancelled.await(4, TimeUnit.SECONDS));
            assertEquals(2, starts.get());
        }
    }

    @Test
    void expiredBudgetDoesNotSubmitMoreWork() {
        var submitted = new AtomicInteger();
        assertEquals(504, assertThrows(BusinessException.class, () ->
                TeamBatch.run(List.of(List.of(), List.of(1)), 2, job -> submitted.incrementAndGet(),
                        Duration.ZERO, (i, inputs) -> report(i))).getCode());
        assertEquals(0, submitted.get());
    }
}
