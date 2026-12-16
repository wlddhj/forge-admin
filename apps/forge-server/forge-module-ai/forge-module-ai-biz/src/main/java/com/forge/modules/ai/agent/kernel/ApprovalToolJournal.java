package com.forge.modules.ai.agent.kernel;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor.ToolRecord;
import com.forge.modules.ai.entity.AiAgentCheckpoint;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.function.Supplier;

/** 审批恢复的工具凭据，存放在独立检查点线程，保留至运行清理。 */
public final class ApprovalToolJournal {
    private final AgentApprovalQueue.Lease lease;
    private final AiAgentCheckpointMapper checkpoints;
    private final ObjectMapper json;

    public ApprovalToolJournal(AgentApprovalQueue.Lease lease, AiAgentCheckpointMapper checkpoints, ObjectMapper json) {
        this.lease = lease;
        this.checkpoints = checkpoints;
        this.json = json;
    }

    /**
     * 以图线程、已持久化决策步和调用序号定位工具。先记发出意图，再在事务外调用，完成后保存结果。
     * 重放前执行 beforeReplay 复核当前授权，通过后只读取已完成的原结果。仅有意图时，无法确认工具是否已收到，终止本次恢复。
     */
    public ToolRecord execute(String graphThread, int step, int index, String tool, Map<String, Object> args,
                              Supplier<ToolRecord> action, Runnable beforeReplay) {
        String thread = graphThread + "-tool-receipt";
        String key = step + "-" + index;
        JsonNode invocation = json.valueToTree(Map.of("tool", tool, "args", args));
        ToolRecord saved = lease.guard(() -> reserve(thread, key, invocation));
        if (saved != null) {
            beforeReplay.run();
            return saved;
        }
        var result = AgentApprovalQueue.withTenant(lease.tenantId(), action);
        lease.guard(() -> {
            int changed = checkpoints.update(null, new LambdaUpdateWrapper<AiAgentCheckpoint>()
                    .eq(AiAgentCheckpoint::getRunId, lease.runId()).eq(AiAgentCheckpoint::getThreadId, thread)
                    .eq(AiAgentCheckpoint::getCheckpointId, key).eq(AiAgentCheckpoint::getNode, "STARTED")
                    .set(AiAgentCheckpoint::getNode, "DONE")
                    .set(AiAgentCheckpoint::getState, json.writeValueAsString(Map.of("invocation", invocation, "result", result))));
            if (changed != 1) throw new UncertainResult();
            return null;
        });
        return result;
    }

    private ToolRecord reserve(String thread, String key, JsonNode invocation) {
        var existing = checkpoints.selectOne(new LambdaQueryWrapper<AiAgentCheckpoint>()
                .eq(AiAgentCheckpoint::getRunId, lease.runId()).eq(AiAgentCheckpoint::getThreadId, thread)
                .eq(AiAgentCheckpoint::getCheckpointId, key));
        if (existing != null) {
            if (!"DONE".equals(existing.getNode())) throw new UncertainResult();
            var state = json.readTree(existing.getState());
            if (!invocation.equals(state.path("invocation"))) throw new UncertainResult();
            return json.treeToValue(state.path("result"), ToolRecord.class);
        }
        var receipt = new AiAgentCheckpoint();
        receipt.setRunId(lease.runId());
        receipt.setTenantId(lease.tenantId());
        receipt.setThreadId(thread);
        receipt.setCheckpointId(key);
        receipt.setNode("STARTED");
        receipt.setState(json.writeValueAsString(Map.of("invocation", invocation)));
        checkpoints.insert(receipt);
        return null;
    }

    /** 无法证明既有调用的结果，禁止自动补发。 */
    public static final class UncertainResult extends RuntimeException {}
}
