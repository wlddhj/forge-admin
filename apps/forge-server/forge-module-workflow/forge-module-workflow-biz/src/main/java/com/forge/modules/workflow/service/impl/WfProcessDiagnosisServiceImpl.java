package com.forge.modules.workflow.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.workflow.callback.CallbackEventType;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse.DeliveryEvidence;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.entity.WfBusinessCallback;
import com.forge.modules.workflow.entity.WfCallbackRecord;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.mapper.WfBusinessCallbackMapper;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.InstanceDiagnosisAdvice;
import com.forge.modules.workflow.service.InstanceDiagnosisAdvice.DeliverySignal;
import com.forge.modules.workflow.service.WfProcessDiagnosisService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
    private final ObjectProvider<InstanceDiagnosisAdvice> adviceProvider;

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
            String node = instance.getCurrentActivityName();
            List<String> findings = node == null || node.isBlank()
                    ? List.of("当前实例尚未结束。")
                    : List.of("当前实例尚未结束，所在节点为「" + node + "」。");
            return new InstanceDiagnosisResponse("流程尚未结束", findings,
                    List.of("查看审批进度，确认当前待处理节点。"), List.of(), null);
        }
        return diagnoseFinished(Long.parseLong(instance.getId()), instance.getProcessDefinitionKey(), endTime);
    }

    private InstanceDiagnosisResponse diagnoseFinished(Long instanceId, String processKey, LocalDateTime endTime) {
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

        List<String> findings = new ArrayList<>();
        List<String> nextSteps = new ArrayList<>();
        List<WfCallbackRecord> evidence = List.copyOf(latestByCallback.values());
        boolean earlierDelivery = !evidence.isEmpty() && recordMapper.exists(terminalRecords(instanceId)
                .lt(WfCallbackRecord::getCreateTime, endTime));
        appendSubscriptionFinding(processKey, latestByCallback, truncated, findings, nextSteps);

        String title = "暂未查到终态回调投递记录";
        String category = "暂缺终态投递证据";
        if (evidence.isEmpty()) {
            findings.add("最新结束时间之后暂无终态回调审计，异步投递仍可能在执行或重试。");
            nextSteps.add("稍后重新排查。若持续无记录，核对终态事件是否进入回调投递流程。");
        } else if (earlierDelivery) {
            title = "查到终态投递记录，事件归属待确认";
            category = "存在较早终态投递";
            findings.add("此实例存在早于本次结束的终态投递。下列记录可能包含旧事件的重发。");
            nextSteps.add("查看投递记录 ID，结合接收方记录核对事件归属。");
        } else {
            title = "已查到终态回调投递记录";
            category = "已有终态投递记录";
            appendDeliveryFindings(evidence, findings, nextSteps);
        }
        if (truncated) {
            findings.add("仅展示最近 " + MAX_RECORDS + " 条投递记录中每个回调的最新一条。");
        }

        InstanceDiagnosisAdvice advice = adviceProvider.getIfAvailable();
        String suggestion = advice == null ? null : advice.suggest(category, evidence.stream()
                .map(record -> new DeliverySignal(isSuccessful(record), record.getHttpStatus(), record.getRetryCount()))
                .toList());
        return new InstanceDiagnosisResponse(title, List.copyOf(findings), List.copyOf(nextSteps),
                evidence.stream().map(WfProcessDiagnosisServiceImpl::toEvidence).toList(), suggestion);
    }

    private void appendSubscriptionFinding(String processKey, Map<Long, WfCallbackRecord> latestByCallback,
                                           boolean truncated, List<String> findings, List<String> nextSteps) {
        List<WfBusinessCallback> matching = callbackMapper.selectList(new LambdaQueryWrapper<WfBusinessCallback>()
                        .select(WfBusinessCallback::getId, WfBusinessCallback::getEvents, WfBusinessCallback::getProcessKey)
                        .eq(WfBusinessCallback::getEnabled, 1))
                .stream()
                .filter(callback -> CallbackEventType.instanceFinished.matchesSubscription(callback, processKey))
                .toList();
        if (matching.isEmpty()) {
            findings.add(processKey == null ? "流程标识暂不可用，未查到覆盖所有流程的已启用终态订阅。"
                    : "当前配置中没有匹配该流程的已启用终态回调订阅。");
            nextSteps.add("核对业务回调的启用状态、订阅事件和流程过滤条件。");
        } else {
            findings.add("当前配置有 " + matching.size() + " 个适用的已启用终态回调订阅。");
            long missing = matching.stream().filter(callback -> !latestByCallback.containsKey(callback.getId())).count();
            if (missing > 0 && !truncated && !latestByCallback.isEmpty()) {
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
}
