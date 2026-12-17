package com.forge.modules.ai.agent.evaluation;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.agent.AgentFailureCode;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.ImportOptions;
import com.forge.modules.ai.dto.agent.Evaluation.Source;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.mapper.AiEvaluationSetMapper;
import com.forge.modules.ai.service.AiAgentRunService;
import com.forge.modules.ai.service.EvaluationPlanner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 从已获授权的运行提炼回归题。仅传递编号、公开场景和固定分类，无权反查运行的用户也不会看到运行内容。 */
@Component
@RequiredArgsConstructor
public class EvaluationSources {
    private final AiAgentRunService runs;
    private final EvaluationStore store;
    private final EvaluationScenarios scenarios;
    private final AiEvaluationSetMapper sets;

    /** 运行入口先鉴权再列出可追加的评测集。直接保存仍会复查版本冲突和来源。 */
    public ImportOptions options(long runId) {
        var source = source(runId);
        return new ImportOptions(source, sets.destinations(store.tenant(), source.target().scenario()));
    }

    /** 原运行服务执行归属校验。未结束、非业务运行和已停用的目标都不能作为新来源。 */
    public Source source(long runId) {
        long tenant = store.tenant();
        if (!EvaluationPlanner.has("ai:agent:query")) throw new BusinessException(403, "无权引用运行");
        var run = runs.getRun(runId);
        if (run == null || !Objects.equals(run.getTenantId(), tenant) || !"BUSINESS".equals(run.getTriggerType())
                || run.getAgentId() == null || !Set.of(AiAgentRun.STATUS_SUCCEEDED, AiAgentRun.STATUS_INVALID_OUTPUT,
                AiAgentRun.STATUS_FAILED).contains(run.getStatus())) {
            throw new BusinessException(404, "没有可提炼的业务运行");
        }
        var target = scenarios.targets().stream().filter(t -> t.id() == run.getAgentId()).findFirst()
                .orElseThrow(() -> new BusinessException("该运行的业务 Agent 未启用或未接入评测"));
        return new Source(target, hint(run));
    }

    /** 历史记录中可能含异常原文。只从枚举取固定提示，禁止把摘要、步骤或原始错误自动带入样本。 */
    private String hint(AiAgentRun run) {
        if (AiAgentRun.STATUS_SUCCEEDED.equals(run.getStatus())) return "复核已完成的业务结果";
        if (AgentFailureCode.INVALID_FORMAT.name().equals(run.getFailureCode())) return "验证输出结构异常";
        if (AgentFailureCode.BUSINESS_REJECTED.name().equals(run.getFailureCode())) return "验证业务校验未通过的情况";
        if (AgentFailureCode.MODEL_TIMEOUT.name().equals(run.getFailureCode())) return "验证超时场景";
        return "复核未完成的业务场景";
    }

    /** 新提炼和修改来源题均重新鉴权。原样保留的已脱敏样本不要求其他维护者有来源运行的读取权。 */
    public void validate(Dataset data, Dataset previous) {
        var original = previous == null ? Set.<Sample>of() : Set.copyOf(previous.samples());
        var ids = data.samples().stream().filter(s -> !original.contains(s))
                .map(Sample::sourceRunId).filter(Objects::nonNull).collect(Collectors.toSet());
        for (long id : ids) {
            if (!source(id).target().scenario().equals(data.scenario())) {
                throw new BusinessException("来源运行与评测场景不符");
            }
        }
    }
}
