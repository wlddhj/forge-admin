package com.forge.modules.ai.cost;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** 在每次真实模型请求的边界计量，主备、并行竞速和协议回退分别领取凭据。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CostMeter {
    private final CostLedger ledger;
    private final CostScope scope;

    /** 跨线程保留调用凭据与取消信号，不持有提示词或响应内容。 */
    public record Ticket(long tenant, String key, long start, long deadline, BooleanSupplier abandoned) {
        private boolean expired() {
            return abandoned.getAsBoolean() || Thread.currentThread().isInterrupted()
                    || deadline != 0 && System.nanoTime() >= deadline;
        }
    }

    /** 在离开登录线程前补齐没有业务运行的直接调用。 */
    public void capture(ChatRequest request) {
        if (request.getCostOrigin() == null) {
            request.setCostOrigin(new Origin(TenantContextHolder.getTenantId(), UserContext.getCurrentUserId(),
                    "CHAT", null, null, null, null, List.of()));
        }
    }

    /** 在交付传输前再次检查超时和竞速取消。预留或标记失败时禁止发送。 */
    public Ticket start(ChatRequest request, AiModelConfig model, Integer limit, BooleanSupplier cancelled) {
        var ticket = hold(request, model, limit, cancelled);
        try {
            dispatch(ticket);
            return ticket;
        } catch (RuntimeException failure) {
            finish(ticket, null, null, 0, false);
            throw failure;
        }
    }

    /** 原生流可识别连接阶段，将预留和实际写入拆开以便释放未发出的请求。 */
    public Ticket hold(ChatRequest request, AiModelConfig model, Integer limit, BooleanSupplier cancelled) {
        capture(request);
        var origin = request.getCostOrigin();
        long tenant = scope.tenant(origin.tenantId());
        try {
            return AgentApprovalQueue.withTenant(tenant, () -> {
                String key = ledger.reserve(tenant, origin, model.getId(), limit);
                var ticket = new Ticket(tenant, key, System.nanoTime(), request.getAgentDeadlineNanos(), cancelled);
                if (ticket.expired()) {
                    finish(ticket, null, null, 0, false);
                    throw new BusinessException(504, "模型调用已取消或超时");
                }
                return ticket;
            });
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("模型费用预留失败 model={} tenant={}", model.getId(), tenant, e);
            throw new BusinessException(503, "模型费用预留失败，请稍后再试");
        }
    }

    /** 同一凭据最多交付一次。连接期间若已取消并释放，行状态校验将阻止继续写入。 */
    public void dispatch(Ticket ticket) {
        if (ticket.expired()) throw new BusinessException(504, "模型调用已取消或超时");
        AgentApprovalQueue.withTenant(ticket.tenant(), () -> {
            ledger.sent(ticket.tenant(), ticket.key());
            return null;
        });
    }

    /** 只取计数，不复制响应。 */
    public void finish(Ticket ticket, ChatResponse result) {
        finish(ticket, result.getInputTokens(), result.getOutputTokens(),
                result.getContent() == null ? 0 : result.getContent().length(), Boolean.TRUE.equals(result.getSuccess()));
    }

    /** 结算故障保留原始预留和调用键供人工查账，不能因此让调用方重放已发送的请求。 */
    public void finish(Ticket ticket, Number input, Number output, long characters, boolean success) {
        try {
            AgentApprovalQueue.withTenant(ticket.tenant(), () -> {
                ledger.finish(ticket.tenant(), ticket.key(), input == null ? null : input.longValue(),
                        output == null ? null : output.longValue(), characters, success,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ticket.start()));
                return null;
            });
        } catch (RuntimeException e) {
            log.error("模型账单收尾失败，需核对 tenant={} key={}", ticket.tenant(), ticket.key(), e);
        }
    }
}
