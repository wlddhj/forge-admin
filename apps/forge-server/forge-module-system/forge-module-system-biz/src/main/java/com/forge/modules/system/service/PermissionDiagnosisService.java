package com.forge.modules.system.service;

import com.forge.modules.system.dto.user.PermissionDiagnosisResponse;

/** 用户管理中的授权诊断和历史类型治理。 */
public interface PermissionDiagnosisService {
    /** 只读实时授权，越界用户统一返回不存在，平台账号只能由平台管理员诊断。 */
    PermissionDiagnosisResponse diagnose(Long id);

    /** 平台逐个将类型 1 转为 0，保留原角色。状态或预期的管理角色变化时拒绝重复操作。 */
    void retireLegacy(Long id, boolean expectedTenantAdminRole);
}
