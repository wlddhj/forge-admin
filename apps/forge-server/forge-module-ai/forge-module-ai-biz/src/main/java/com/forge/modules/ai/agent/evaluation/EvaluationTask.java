package com.forge.modules.ai.agent.evaluation;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
import com.forge.modules.ai.api.agent.task.AgentTaskDefinition;
import com.forge.modules.ai.api.agent.task.AgentTaskFailure;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.dto.agent.Evaluation.Checkpoint;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Model;
import com.forge.modules.ai.dto.agent.Evaluation.Plan;
import com.forge.modules.ai.dto.agent.Evaluation.Ticket;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiEvaluationItem;
import com.forge.modules.ai.service.AiUsageRecorder;
import com.forge.modules.ai.service.EvaluationPlanner;
import com.forge.modules.ai.service.EvaluationPlanner.Side;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 统一任务中心按样本交替执行两侧，每次只调用一次决策模型，完全隔离业务工具、审批和消息。 */
@Component
@RequiredArgsConstructor
public class EvaluationTask implements AgentTaskDefinition<Ticket, Checkpoint, Ticket> {
    public static final String CODE = "ai-evaluation";
    private static final int TIMEOUT = 12;
    private static final int MAX_OUTPUT = 6000;
    private final EvaluationStore store;
    private final EvaluationPlanner planner;
    private final EvaluationRules rules;
    private final LlmClient llm;
    private final AiUsageRecorder usage;
    private final ObjectMapper json;

    @Override public String code() { return CODE; }
    @Override public Class<Ticket> inputType() { return Ticket.class; }
    @Override public Class<Checkpoint> checkpointType() { return Checkpoint.class; }
    @Override public Class<Ticket> resultType() { return Ticket.class; }
    @Override public String activeGroup(String scope, String subject) { return scope; }

    /** 领取和重试时重新检查发起人的试跑权限。 */
    @Override
    public Set<String> permissions(String scope) {
        return Set.of("ai:evaluation:query", "ai:evaluation:run", "ai:agent:query", "ai:agent:run", "ai:agent:trial");
    }

    @Override public void authorize(String scope) { store.tenant(); }

    /** 提交后仅允许按原指纹继续。同一侧调用失败属于评测结果，不中断后续样本。 */
    @Override
    public Ticket execute(Ticket input, Context<Checkpoint> context) {
        var batch = store.batch(input.batchId(), false);
        if (!Objects.equals(batch.getCreateBy(), context.userId())) throw new BusinessException(403, "评测任务归属不符");
        var set = store.dataset(batch.getSetId());
        var plan = json.readValue(batch.getPlanJson(), Plan.class);
        var sides = planner.prepare(plan.start(), set, plan);
        var data = json.readValue(set.getContent(), Dataset.class);
        var samples = data.samples();
        if (context.completed() != (context.checkpoint() == null ? 0 : context.checkpoint().saved())) {
            throw new AgentTaskFailure("评测进度不一致，请重新评测", null);
        }
        for (int i = context.completed(); i < samples.size() * 2; i++) {
            int number = i / 2 + 1;
            boolean base = i % 2 == 0;
            context.progress("样本 " + number + " / " + samples.size() + (base ? " · 基准" : " · 候选"));
            var item = invoke(batch, context.userId(), data.grading(), samples.get(number - 1), base ? sides.base() : sides.candidate());
            item.setBatchId(batch.getId());
            item.setSampleNo(number);
            item.setSide(base ? "BASE" : "CANDIDATE");
            store.record(item, context, i + 1);
        }
        return input;
    }

    /** 用固定字段顺序序列化，模型收到的内容不随 JVM 的 Map 迭代顺序变化。 */
    private record Input(String question, String mockResult) {}

    private AiEvaluationItem invoke(AiEvaluationBatch batch, long user, Strategy strategy, Sample sample, Side side) {
        var item = new AiEvaluationItem();
        // 不序列化整个样本，预期事实、禁止结论和评分锚点不能进入模型输入。
        var body = json.writeValueAsString(new Input(sample.input(), sample.mockResult()));
        var message = new ChatRequest.MessageItem();
        message.setRole("system");
        message.setContent(side.system());
        var request = new ChatRequest();
        request.setCostOrigin(new Origin(batch.getTenantId(), user, "EVALUATION", batch.getAgentId(), null,
                batch.getTaskId(), batch.getId(), side.arm().skills()));
        request.setMessages(List.of(message));
        request.setContent(ConversationalAssistantGraph.applyTemplate(side.template(), body, true));
        request.setTemperature(0.0);
        request.setMaxTokens(side.model().getMaxTokens());
        request.setJsonObjectOutput(true);
        long start = System.nanoTime();
        request.setAgentDeadlineNanos(start + TimeUnit.SECONDS.toNanos(TIMEOUT));
        ChatResponse response = null;
        try {
            response = llm.chatForDecision(request, side.model(), null, null, Duration.ofSeconds(TIMEOUT));
        } catch (BusinessException denied) {
            throw denied;
        } catch (RuntimeException ignored) {
            // 供应商异常可能包含服务地址、请求体和凭据，只记统一失败原因。
        }
        int ms = (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        boolean ok = response != null && Boolean.TRUE.equals(response.getSuccess());
        item.setDurationMs(ms);
        if (response != null) {
            item.setInputTokens(known(response.getInputTokens()));
            item.setOutputTokens(known(response.getOutputTokens()));
        }
        usage.record(user, side.model().getId(), ok, Objects.requireNonNullElse(item.getInputTokens(), 0),
                Objects.requireNonNullElse(item.getOutputTokens(), 0), ms);
        item.setEstimatedCost(cost(item, side.arm().model()));
        String output = ok ? Objects.toString(response.getContent(), "") : "";
        boolean truncated = output.length() > MAX_OUTPUT;
        item.setOutputText(truncated ? output.substring(0, MAX_OUTPUT - 1) + "…" : output);
        var grade = !ok ? new EvaluationRules.Grade("FAILED", "模型调用失败或超时")
                : truncated ? new EvaluationRules.Grade("FORMAT", "输出超长，仅保留前段")
                : rules.grade(strategy, sample, output);
        item.setOutcome(grade.outcome());
        item.setReason(grade.reason());
        return item;
    }

    private Integer known(Integer n) {
        // 部分供应商的适配器缺失 usage 时回填 0，非空评测请求不能据此认定免费。
        return n == null || n <= 0 ? null : n;
    }

    private BigDecimal cost(AiEvaluationItem row, Model model) {
        if (model.inputPrice() == null || model.outputPrice() == null || model.inputPrice().signum() <= 0
                || model.outputPrice().signum() <= 0 || row.getInputTokens() == null || row.getOutputTokens() == null) return null;
        return model.inputPrice().multiply(BigDecimal.valueOf(row.getInputTokens()))
                .add(model.outputPrice().multiply(BigDecimal.valueOf(row.getOutputTokens())))
                .movePointLeft(3).setScale(9, RoundingMode.HALF_UP);
    }
}
