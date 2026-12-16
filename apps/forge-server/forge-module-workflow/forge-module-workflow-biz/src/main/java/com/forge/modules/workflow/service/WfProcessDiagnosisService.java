package com.forge.modules.workflow.service;

import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;

/** 流程实例的只读回调诊断服务。 */
public interface WfProcessDiagnosisService {

    /**
     * 排查工作流、租户或平台管理员在当前租户内看到的实例。
     * 调用方须同时校验实例查询和回调查询权限。
     *
     * @param instanceId 当前流程实例 ID
     * @return 包含诊断、下一步和投递证据的只读结果
     */
    InstanceDiagnosisResponse diagnose(String instanceId);
}
