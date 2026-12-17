package com.forge.modules.system.dto.user;

import java.util.List;

/**
 * 当前业务租户内单个账号的即时授权解释。只提供核验所需字段，不包含个人联系方式和认证凭据。
 *
 * @param accountType 0 角色授权、1 历史管理员、2 平台超管
 * @param enabled 账号是否启用，停用时管理身份、数据范围和权限码均不生效
 * @param tenantAdminRole 是否绑定启用的 TENANT_ADMIN，供历史账号转换前核对
 * @param dataScope 启用账号实际使用的 sys_data_scope 码值，停用为 null
 * @param departmentIds 部门类范围命中的部门，全部和本人范围不枚举
 * @param permissions 已生效权限码，按码值去重
 * @param sources 角色绑定的菜单权限来源，包含受限和停用项
 */
public record PermissionDiagnosisResponse(Long userId, String username, Long tenantId, Integer accountType,
                                         boolean enabled, boolean platformAdmin, boolean tenantAdmin,
                                         boolean tenantAdminRole, String dataScope, List<Long> departmentIds,
                                         List<Role> roles, List<String> permissions, List<Source> sources) {

    /** 绑定的未删除角色。active 表示角色本身启用，scope 为解析后的数据范围，停用时为空。 */
    public record Role(Long id, String name, String code, boolean active, String scope) {}

    /** 每条来源单独判定。reason 为 null 表示此条授权生效，同一权限码可以有多个来源。 */
    public record Source(Long roleId, Long menuId, String menuName, String permission, String reason) {}
}
