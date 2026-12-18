package com.forge.modules.workflow.framework.ai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.McpReceiptSource;
import com.forge.modules.workflow.callback.CallbackEventType;
import com.forge.modules.workflow.entity.WfBusinessCallback;
import com.forge.modules.workflow.entity.WfCallbackRecord;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.mapper.WfBusinessCallbackMapper;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 单实例回执取证。回调编号由服务端白名单指定，不能用其他订阅的投递编号跨服务查询。 */
@Component
@RequiredArgsConstructor
public class WorkflowReceiptSource implements McpReceiptSource {
    private final TenantProperties tenants;
    private final WfProcessInstanceService instances;
    private final WfBusinessCallbackMapper callbacks;
    private final WfCallbackRecordMapper records;

    /** 每次查询重读实例与订阅，排除旧终态、失败投递和已停用订阅。 */
    @Override
    public String authorize(long tenantId, long callbackId, long instanceId, long recordId) {
        if (!WorkflowPermissionSupport.canDiagnose()
                || !WorkflowPermissionSupport.hasAuthority("workflow:instance:query")
                || !WorkflowPermissionSupport.hasAuthority("workflow:callback:query")
                || (Boolean.TRUE.equals(tenants.getEnable())
                ? TenantContextHolder.isIgnore() || !Long.valueOf(tenantId).equals(TenantContextHolder.getTenantId())
                : tenantId != 1)) {
            throw denied();
        }
        var instance = instances.getInstanceById(Long.toString(instanceId));
        if (instance == null || !Long.toString(instanceId).equals(instance.getId()) || instance.getEndTime() == null) {
            throw denied();
        }
        var callback = callbacks.selectOne(new LambdaQueryWrapper<WfBusinessCallback>()
                .select(WfBusinessCallback::getId, WfBusinessCallback::getEvents, WfBusinessCallback::getProcessKey)
                .eq(WfBusinessCallback::getTenantId, tenantId)
                .eq(WfBusinessCallback::getId, callbackId).eq(WfBusinessCallback::getEnabled, 1));
        if (callback == null || !CallbackEventType.instanceFinished.matchesSubscription(
                callback, instance.getProcessDefinitionKey())) {
            throw denied();
        }
        // 先找本次终态下的最新记录再校验状态，避免新的失败记录被旧的成功记录掩盖。
        var record = records.selectOne(new LambdaQueryWrapper<WfCallbackRecord>()
                .select(WfCallbackRecord::getId, WfCallbackRecord::getStatus,
                        WfCallbackRecord::getHttpStatus, WfCallbackRecord::getPayload)
                .eq(WfCallbackRecord::getTenantId, tenantId).eq(WfCallbackRecord::getCallbackId, callbackId)
                .eq(WfCallbackRecord::getInstanceId, instanceId)
                .eq(WfCallbackRecord::getEventType, CallbackEventType.instanceFinished.name())
                .ge(WfCallbackRecord::getCreateTime, instance.getEndTime())
                .orderByDesc(WfCallbackRecord::getCreateTime, WfCallbackRecord::getId).last("LIMIT 1"));
        if (record == null || !Long.valueOf(recordId).equals(record.getId()) || !"SUCCESS".equals(record.getStatus())
                || record.getHttpStatus() == null || record.getHttpStatus() / 100 != 2
                || record.getPayload() == null || record.getPayload().isBlank()) {
            throw denied();
        }
        try {
            byte[] bytes = record.getPayload().getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static BusinessException denied() {
        return new BusinessException(403, "当前投递不在回执查询范围内");
    }
}
