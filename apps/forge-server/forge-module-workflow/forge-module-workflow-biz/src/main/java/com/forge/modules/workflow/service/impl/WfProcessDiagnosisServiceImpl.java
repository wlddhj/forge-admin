package com.forge.modules.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.workflow.callback.CallbackEventType;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DeliveryEvidence;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DiagnosisMode;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DiagnosisStep;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.entity.WfBusinessCallback;
import com.forge.modules.workflow.entity.WfCallbackRecord;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.ai.WorkflowApprovalTimeline;
import com.forge.modules.workflow.mapper.WfBusinessCallbackMapper;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Conclusion;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.DeliverySignal;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Evidence;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.EvidenceAccess;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Focus;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Investigation;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Observation;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Scope;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent.Tool;
import com.forge.modules.workflow.service.WfProcessDiagnosisService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 依据同租户的流程实例、终态回调订阅和投递审计，定位外部业务未同步的排查环节。
 */
@Service
@RequiredArgsConstructor
public class WfProcessDiagnosisServiceImpl implements WfProcessDiagnosisService {

    private static final int MAX_RECORDS = 50;

    private final WfProcessInstanceService instanceService;
    private final WfCallbackRecordMapper recordMapper;
    private final WfBusinessCallbackMapper callbackMapper;
    private final TenantProperties tenantProperties;
    private final ObjectProvider<InstanceDiagnosisAgent> agentProvider;

    @Override
    public InstanceDiagnosisResponse diagnose(String instanceId) {
        // 平台超管使用独立账户类型和 SUPER_ADMIN 角色。诊断仍在当前选定的租户内执行。
        UserContext user = UserContext.get();
        boolean platformAdmin = user != null && user.isPlatformAdmin();
        if (!platformAdmin && !WorkflowPermissionSupport.hasWorkflowAdminRole()) {
            throw new BusinessException(403, "仅工作流管理员可排查流程异常");
        }
        if (Boolean.TRUE.equals(tenantProperties.getEnable())
                && (TenantContextHolder.getTenantId() == null || TenantContextHolder.isIgnore())) {
            throw new BusinessException(403, "缺少有效的租户查询范围");
        }
        ProcessInstanceResponse instance = instanceService.getInstanceById(instanceId);
        LocalDateTime endTime = instance.getEndTime();
        if (endTime == null) {
            return diagnoseOngoing(instance);
        }
        return diagnoseFinished(Long.parseLong(instance.getId()), instance.getProcessDefinitionKey(), endTime);
    }

    /** 未结束实例使用已授权的审批详情，模型只能选择本轮存在的时间线证据。 */
    private InstanceDiagnosisResponse diagnoseOngoing(ProcessInstanceResponse instance) {
        String node = instance.getCurrentActivityName();
        String initial = node == null || node.isBlank() ? "当前实例尚未结束。"
                : "当前实例尚未结束，所在节点为「" + node + "」。";
        List<String> findings = new ArrayList<>(List.of(initial));
        List<DiagnosisStep> steps = new ArrayList<>(List.of(new DiagnosisStep("核验流程实例", initial, DiagnosisMode.RULE)));
        var timeline = loadApprovalTimeline(instance.getId());
        InstanceDiagnosisAgent agent = agentProvider.getIfAvailable();
        Investigation run = null;
        if (agent != null && !timeline.isEmpty()) {
            var evidence = WorkflowApprovalTimeline.evidence(timeline);
            var scope = new Scope(UserContext.getCurrentUserId(), TenantContextHolder.getTenantId(), instance.getId());
            var references = timeline.stream().map(WorkflowApprovalTimeline.Entry::reference).toList();
            run = agent.investigate(scope, new EvidenceAccess(tool -> {
                if (tool != Tool.APPROVAL_TIMELINE) throw new IllegalArgumentException("本轮仅允许查询审批时间线");
                return evidence;
            }, (conclusion, observed) -> {
                boolean valid = conclusion.focus() == Focus.APPROVAL_PROGRESS && !conclusion.references().isEmpty()
                        && new HashSet<>(conclusion.references()).size() == conclusion.references().size()
                        && references.containsAll(conclusion.references())
                        && observed.stream().anyMatch(value -> value.tool() == Tool.APPROVAL_TIMELINE && evidence.equals(value.evidence()));
                return valid ? "已核验本轮流程审批时间线" : null;
            }, true));
        }
        var mode = run != null && run.conclusion() != null ? DiagnosisMode.AGENT : DiagnosisMode.RULE;
        if (!timeline.isEmpty()) {
            var selected = mode == DiagnosisMode.AGENT ? run.conclusion().references() : List.<String>of();
            timeline.stream().filter(entry -> entry.action() == null || selected.isEmpty() || selected.contains(entry.reference()))
                    .map(WorkflowApprovalTimeline.Entry::finding).forEach(findings::add);
            var source = run != null && run.observations().stream().anyMatch(value -> value.tool() == Tool.APPROVAL_TIMELINE)
                    ? DiagnosisMode.AGENT : DiagnosisMode.RULE;
            steps.add(new DiagnosisStep("查询审批时间线", WorkflowApprovalTimeline.evidence(timeline).summary(), source));
        }
        return new InstanceDiagnosisResponse("流程尚未结束", List.copyOf(findings),
                List.of("查看审批进度，确认当前待处理节点。"), List.of(), null, mode,
                List.copyOf(steps), List.of(), run == null || run.runId() == null ? null : run.runId().toString());
    }

    private List<WorkflowApprovalTimeline.Entry> loadApprovalTimeline(String instanceId) {
        try {
            return WorkflowApprovalTimeline.entries(instanceService.getApprovalDetail(instanceId), LocalDateTime.now());
        } catch (BusinessException unavailable) {
            // 存量实例缺少模型或并发结束时，仍能展示已查到的实例状态。
            if (!Integer.valueOf(404).equals(unavailable.getCode())) throw unavailable;
            return List.of();
        }
    }

    private InstanceDiagnosisResponse diagnoseFinished(Long instanceId, String processKey, LocalDateTime endTime) {
        DiagnosisRun run = new DiagnosisRun(instanceId, processKey, endTime);
        InstanceDiagnosisAgent agent = agentProvider.getIfAvailable();
        Scope scope = new Scope(UserContext.getCurrentUserId(), TenantContextHolder.getTenantId(), instanceId.toString());
        var access = new EvidenceAccess(run::queryEvidence, (conclusion, evidence) ->
                validateReferences(conclusion, evidence) == null ? null : focusTitle(conclusion.focus(), processKey));
        Investigation investigation = agent == null ? null : agent.investigate(scope, access);
        if (investigation != null) {
            run.runId = investigation.runId();
            investigation.observations().forEach(observation ->
                    run.accept(observation.tool(), observation.evidence(), DiagnosisMode.AGENT));
        }
        Conclusion conclusion = investigation == null ? null : investigation.conclusion();
        List<String> citedIds = conclusion == null ? null : validateReferences(conclusion, investigation.observations());
        if (citedIds == null) {
            // 模型中断或结论缺证据时，只补查尚未取得的证据，并如实记录其来源。
            run.readIfMissing(Tool.TERMINAL_DELIVERIES);
            run.readIfMissing(Tool.CALLBACK_SUBSCRIPTIONS);
            return renderDiagnosis(run, null, List.of());
        }
        return renderDiagnosis(run, conclusion.focus(), citedIds);
    }

    private DeliverySnapshot queryDeliveries(Long instanceId, LocalDateTime endTime) {
        List<WfCallbackRecord> recent = recordMapper.selectList(terminalRecords(instanceId)
                .select(WfCallbackRecord::getId, WfCallbackRecord::getCallbackId, WfCallbackRecord::getCallbackName,
                        WfCallbackRecord::getStatus, WfCallbackRecord::getHttpStatus, WfCallbackRecord::getRetryCount,
                        WfCallbackRecord::getCreateTime)
                .ge(WfCallbackRecord::getCreateTime, endTime)
                .orderByDesc(WfCallbackRecord::getCreateTime, WfCallbackRecord::getId)
                .last("LIMIT " + (MAX_RECORDS + 1)));
        boolean truncated = recent.size() > MAX_RECORDS;
        Map<Long, WfCallbackRecord> latestByCallback = new LinkedHashMap<>();
        recent.stream().limit(MAX_RECORDS)
                .forEach(record -> latestByCallback.putIfAbsent(record.getCallbackId(), record));

        boolean earlierDelivery = !latestByCallback.isEmpty() && recordMapper.exists(terminalRecords(instanceId)
                .lt(WfCallbackRecord::getCreateTime, endTime));
        return new DeliverySnapshot(latestByCallback, earlierDelivery, truncated);
    }

    private List<WfBusinessCallback> querySubscriptions(String processKey) {
        return callbackMapper.selectList(new LambdaQueryWrapper<WfBusinessCallback>()
                        .select(WfBusinessCallback::getId, WfBusinessCallback::getEvents, WfBusinessCallback::getProcessKey)
                        .eq(WfBusinessCallback::getEnabled, 1))
                .stream()
                .filter(callback -> CallbackEventType.instanceFinished.matchesSubscription(callback, processKey))
                .toList();
    }

    private InstanceDiagnosisResponse renderDiagnosis(DiagnosisRun run, Focus focus, List<String> citedIds) {
        List<String> findings = new ArrayList<>();
        List<String> nextSteps = new ArrayList<>();
        DeliverySnapshot deliveries = run.deliveries;
        List<WfCallbackRecord> evidence = List.copyOf(deliveries.latestByCallback().values());
        if (run.subscriptions != null) {
            appendSubscriptionFinding(run.processKey, run.subscriptions, deliveries, findings, nextSteps);
        }

        String title = "暂未查到终态回调投递记录";
        if (evidence.isEmpty()) {
            findings.add("最新结束时间之后暂无终态回调审计，异步投递仍可能在执行或重试。");
            nextSteps.add("稍后重新排查。若持续无记录，核对终态事件是否进入回调投递流程。");
        } else if (deliveries.earlierDelivery()) {
            title = "查到终态投递记录，事件归属待确认";
            findings.add("此实例存在早于本次结束的终态投递。下列记录可能包含旧事件的重发。");
            nextSteps.add("查看投递记录 ID，结合接收方记录核对事件归属。");
        } else {
            title = "已查到终态回调投递记录";
            appendDeliveryFindings(evidence, findings, nextSteps);
        }
        if (deliveries.truncated()) {
            findings.add("仅展示最近 " + MAX_RECORDS + " 条投递记录中每个回调的最新一条。");
        }
        DiagnosisMode mode = DiagnosisMode.RULE;
        if (focus != null) {
            title = focusTitle(focus, run.processKey);
            mode = DiagnosisMode.AGENT;
        }
        return new InstanceDiagnosisResponse(title, List.copyOf(findings), List.copyOf(nextSteps),
                evidence.stream().map(WfProcessDiagnosisServiceImpl::toEvidence).toList(), null, mode,
                List.copyOf(run.steps), citedIds, run.runId == null ? null : run.runId.toString());
    }

    private static String focusTitle(Focus focus, String processKey) {
        return switch (focus) {
            case DELIVERY_FAILED -> "查到终态回调投递失败";
            case DELIVERY_SUCCEEDED -> "查到终态回调投递成功";
            case DELIVERY_NEEDS_VERIFICATION -> "查到终态投递记录，事件归属待确认";
            case NO_DELIVERY_RECORD -> "当前有终态回调订阅，暂未查到投递记录";
            case NO_MATCHING_SUBSCRIPTION -> processKey == null ? "暂未查到覆盖所有流程的终态回调订阅"
                    : "当前没有匹配该流程的终态回调订阅";
            case APPROVAL_PROGRESS -> "已核验本轮流程审批时间线";
        };
    }

    private static void appendSubscriptionFinding(String processKey, List<WfBusinessCallback> matching,
                                                  DeliverySnapshot deliveries, List<String> findings,
                                                  List<String> nextSteps) {
        if (matching.isEmpty()) {
            findings.add(processKey == null ? "流程标识暂不可用，未查到覆盖所有流程的已启用终态订阅。"
                    : "当前配置中没有匹配该流程的已启用终态回调订阅。");
            nextSteps.add("核对业务回调的启用状态、订阅事件和流程过滤条件。");
        } else {
            findings.add("当前配置有 " + matching.size() + " 个适用的已启用终态回调订阅。");
            long missing = matching.stream()
                    .filter(callback -> !deliveries.latestByCallback().containsKey(callback.getId())).count();
            if (missing > 0 && !deliveries.truncated() && !deliveries.latestByCallback().isEmpty()) {
                findings.add("其中 " + missing + " 个订阅在本次结束后的时间窗口中暂未查到记录。");
                nextSteps.add("稍后核对仍缺投递记录的回调订阅。");
            }
        }
    }

    private static void appendDeliveryFindings(List<WfCallbackRecord> evidence,
                                               List<String> findings, List<String> nextSteps) {
        long succeeded = evidence.stream().filter(WfProcessDiagnosisServiceImpl::isSuccessful).count();
        long failed = evidence.size() - succeeded;
        if (succeeded > 0) {
            findings.add(succeeded + " 个回调的最近记录显示投递成功。外部业务处理状态仍待接收方确认。");
            nextSteps.add("在接收方核对事件是否入队、业务是否处理完成。");
        }
        if (failed > 0) {
            findings.add(failed + " 个回调的最近记录显示投递失败。");
            nextSteps.add("查看失败记录的 HTTP 状态和重试次数，再核对接收方服务及日志。");
        }
    }

    private static LambdaQueryWrapper<WfCallbackRecord> terminalRecords(Long instanceId) {
        // 租户拦截器与现有回调审计一致。实例、事件和时间都在数据库中过滤。
        return new LambdaQueryWrapper<WfCallbackRecord>()
                .eq(WfCallbackRecord::getInstanceId, instanceId)
                .eq(WfCallbackRecord::getEventType, CallbackEventType.instanceFinished.name());
    }

    private static boolean isSuccessful(WfCallbackRecord record) {
        return "SUCCESS".equals(record.getStatus());
    }

    private static DeliveryEvidence toEvidence(WfCallbackRecord record) {
        return new DeliveryEvidence(String.valueOf(record.getId()), record.getCallbackName(),
                isSuccessful(record) ? "投递成功" : "投递失败",
                record.getHttpStatus(), record.getRetryCount(), record.getCreateTime());
    }

    /** 同一时间窗口中每个回调的最近记录，保持证据显示顺序。 */
    private record DeliverySnapshot(Map<Long, WfCallbackRecord> latestByCallback, boolean earlierDelivery,
                                    boolean truncated) {
    }

    private record SubscriptionSnapshot(List<WfBusinessCallback> subscriptions) {
    }

    /** 同一套业务规则验收 Agent 结果和页面引用，证据只来自本轮已经完成的查询。 */
    private static List<String> validateReferences(Conclusion conclusion, List<Observation> evidence) {
        if (conclusion.focus() == null || conclusion.references() == null) {
            return null;
        }
        DeliverySnapshot deliveries = null;
        SubscriptionSnapshot subscriptions = null;
        for (Observation observation : evidence) {
            if (observation.tool() == Tool.TERMINAL_DELIVERIES && observation.evidence().value() instanceof DeliverySnapshot snapshot) {
                deliveries = snapshot;
            } else if (observation.tool() == Tool.CALLBACK_SUBSCRIPTIONS && observation.evidence().value() instanceof SubscriptionSnapshot snapshot) {
                subscriptions = snapshot;
            }
        }
        if (deliveries == null) {
            return null;
        }
        Map<String, WfCallbackRecord> recordsByReference = new LinkedHashMap<>();
        for (WfCallbackRecord record : deliveries.latestByCallback().values()) {
            recordsByReference.put("D" + (recordsByReference.size() + 1), record);
        }
        List<String> references = conclusion.references();
        if (new HashSet<>(references).size() != references.size() || !recordsByReference.keySet().containsAll(references)) {
            return null;
        }
        List<WfCallbackRecord> cited = references.stream().map(recordsByReference::get).toList();
        boolean missingDelivery = recordsByReference.isEmpty() && subscriptions != null;
        boolean valid = switch (conclusion.focus()) {
            case DELIVERY_FAILED -> !deliveries.earlierDelivery() && !cited.isEmpty()
                    && cited.stream().noneMatch(WfProcessDiagnosisServiceImpl::isSuccessful);
            case DELIVERY_SUCCEEDED -> !deliveries.earlierDelivery() && !cited.isEmpty()
                    && cited.stream().allMatch(WfProcessDiagnosisServiceImpl::isSuccessful);
            case DELIVERY_NEEDS_VERIFICATION -> deliveries.earlierDelivery() && !cited.isEmpty();
            case NO_DELIVERY_RECORD -> missingDelivery && !subscriptions.subscriptions().isEmpty();
            case NO_MATCHING_SUBSCRIPTION -> missingDelivery && subscriptions.subscriptions().isEmpty();
            case APPROVAL_PROGRESS -> false;
        };
        return valid ? cited.stream().map(record -> String.valueOf(record.getId())).toList() : null;
    }

    /**
     * 工具线程按固定范围读取证据，返回的快照由原请求线程归集和校验。
     */
    private final class DiagnosisRun {

        private final Long instanceId;
        private final String processKey;
        private final LocalDateTime endTime;
        private final List<DiagnosisStep> steps = new ArrayList<>();
        private DeliverySnapshot deliveries;
        private List<WfBusinessCallback> subscriptions;
        private Long runId;

        private DiagnosisRun(Long instanceId, String processKey, LocalDateTime endTime) {
            this.instanceId = instanceId;
            this.processKey = processKey;
            this.endTime = endTime;
            steps.add(new DiagnosisStep("核验流程实例", "已确认当前实例结束。", DiagnosisMode.RULE));
        }

        private Evidence queryEvidence(Tool tool) {
            return switch (tool) {
                case TERMINAL_DELIVERIES -> deliveryEvidence();
                case CALLBACK_SUBSCRIPTIONS -> subscriptionEvidence();
                case APPROVAL_TIMELINE -> throw new IllegalArgumentException("终态回调诊断不读取审批时间线");
            };
        }

        private Evidence deliveryEvidence() {
            DeliverySnapshot snapshot = queryDeliveries(instanceId, endTime);
            List<DeliverySignal> signals = new ArrayList<>();
            for (WfCallbackRecord record : snapshot.latestByCallback().values()) {
                signals.add(new DeliverySignal("D" + (signals.size() + 1), isSuccessful(record),
                        record.getHttpStatus(), record.getRetryCount()));
            }
            String summary = signals.isEmpty() ? "本次结束后暂未查到终态投递记录。"
                    : "查到 " + signals.size() + " 个回调的最近记录。";
            if (snapshot.earlierDelivery()) {
                summary += "存在较早投递，当前事件归属待核实。";
            }
            return new Evidence(Map.of("records", List.copyOf(signals), "earlierDelivery", snapshot.earlierDelivery(),
                    "truncated", snapshot.truncated()), snapshot, summary);
        }

        private Evidence subscriptionEvidence() {
            List<WfBusinessCallback> matches = querySubscriptions(processKey);
            String summary = "查到 " + matches.size() + " 个已启用的终态回调订阅。";
            if (processKey == null) {
                summary += "流程标识暂不可用，本次仅核对全流程订阅。";
            }
            return new Evidence(Map.of("matchingCount", matches.size(), "processKeyKnown", processKey != null),
                    new SubscriptionSnapshot(matches), summary);
        }

        private void readIfMissing(Tool tool) {
            boolean missing = switch (tool) {
                case TERMINAL_DELIVERIES -> deliveries == null;
                case CALLBACK_SUBSCRIPTIONS -> subscriptions == null;
                case APPROVAL_TIMELINE -> false;
            };
            if (missing) {
                accept(tool, queryEvidence(tool), DiagnosisMode.RULE);
            }
        }

        private void accept(Tool tool, Evidence evidence, DiagnosisMode source) {
            switch (tool) {
                case TERMINAL_DELIVERIES -> {
                    if (deliveries == null && evidence.value() instanceof DeliverySnapshot snapshot) {
                        deliveries = snapshot;
                        steps.add(new DiagnosisStep("查询终态投递", evidence.summary(), source));
                    }
                }
                case CALLBACK_SUBSCRIPTIONS -> {
                    if (subscriptions == null && evidence.value() instanceof SubscriptionSnapshot snapshot) {
                        subscriptions = snapshot.subscriptions();
                        steps.add(new DiagnosisStep("核对回调订阅", evidence.summary(), source));
                    }
                }
                case APPROVAL_TIMELINE -> { /* 活动实例由审批时间线分支处理。 */ }
            }
        }

    }
}
