package com.forge.common.utils;

import com.forge.common.enumeration.DataScope;
import com.forge.modules.system.entity.SysRole;
import com.forge.modules.system.entity.SysUser;
import lombok.extern.slf4j.Slf4j;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 数据权限工具类
 *
 * @author standadmin
 */
@Slf4j
public class DataScopeUtils {

    /**
     * 构建数据权限 SQL 过滤条件
     *
     * @param user 当前用户
     * @param userAlias 用户表别名
     * @param deptAlias 部门表别名
     * @return SQL 过滤条件
     */
    public static String buildDataScopeFilter(SysUser user, String userAlias, String deptAlias) {
        if (user == null) {
            return "1=0";
        }

        // 获取用户的最大数据权限范围
        DataScope dataScope = getMaxDataScope(user);
        if (dataScope == null) {
            return "1=0";
        }

        Long deptId = user.getDeptId();

        switch (dataScope) {
            case ALL:
                // 全部数据权限
                return null;

            case CUSTOM:
                // 自定义数据权限（需要从角色配置的部门中获取）
                return buildCustomDataScope(user, userAlias);

            case DEPT:
                // 本部门数据权限
                if (deptId != null) {
                    return String.format("%s.dept_id = %d", userAlias, deptId);
                }
                return "1=0";

            case DEPT_AND_CHILD:
                // 本部门及以下数据权限
                if (deptId != null) {
                    List<Long> deptIds = DeptDataScopeUtils.getChildDeptIds(deptId);
                    if (deptIds.isEmpty()) {
                        return String.format("%s.dept_id = %d", userAlias, deptId);
                    }
                    String deptIdsStr = deptIds.stream()
                            .map(String::valueOf)
                            .collect(Collectors.joining(","));
                    return String.format("%s.dept_id IN (%s)", userAlias, deptIdsStr);
                }
                return "1=0";

            case SELF:
                // 仅本人数据权限
                return String.format("%s.id = %d", userAlias, user.getId());

            default:
                return "1=0";
        }
    }

    /**
     * 获取用户的最大数据权限范围
     *
     * @param user 用户
     * @return 数据权限范围
     */
    public static DataScope getMaxDataScope(SysUser user) {
        if (user.getRoles() == null || user.getRoles().isEmpty()) {
            return DataScope.SELF;
        }

        // 按权限范围从小到大排序
        List<DataScope> scopes = user.getRoles().stream()
                .filter(role -> role != null && Integer.valueOf(1).equals(role.getStatus()))
                .map(SysRole::getDataScope)
                .filter(Objects::nonNull)
                .map(dataScopeStr -> {
                    try {
                        return DataScope.fromValue(dataScopeStr);
                    } catch (IllegalArgumentException e) {
                        log.warn("无效的数据权限值: {}", dataScopeStr);
                        return null;
                    }
                })
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.comparing(DataScope::getValue))
                .collect(Collectors.toList());

        if (scopes.isEmpty()) {
            return DataScope.SELF;
        }

        // 返回最大的权限范围（最小的数值）
        return scopes.get(0);
    }

    /** 兼容旧调用方。只合并启用的自定义范围，未配置部门时无可见记录。 */
    private static List<Long> customDepartments(SysUser user) {
        if (user.getRoles() == null) return List.of();
        return user.getRoles().stream()
                .filter(role -> role != null && Integer.valueOf(1).equals(role.getStatus())
                        && DataScope.CUSTOM.getValue().equals(role.getDataScope()) && role.getDeptIds() != null)
                .flatMap(role -> role.getDeptIds().stream())
                .filter(id -> id != null && id > 0).distinct().toList();
    }

    private static String buildCustomDataScope(SysUser user, String deptAlias) {
        List<Long> deptIds = customDepartments(user);
        if (deptIds.isEmpty()) return "1=0";

        // 构建自定义部门权限 SQL
        if (deptIds.size() == 1) {
            return String.format("%s.dept_id = %d", deptAlias, deptIds.get(0));
        } else {
            String deptIdsStr = deptIds.stream()
                    .map(String::valueOf)
                    .collect(Collectors.joining(", "));
            return String.format("%s.dept_id IN (%s)", deptAlias, deptIdsStr);
        }
    }

    /**
     * 检查用户是否有指定部门的数据权限
     *
     * @param user 用户
     * @param deptId 部门ID
     * @return 是否有权限
     */
    public static boolean hasDataScopePermission(SysUser user, Long deptId) {
        if (user == null || deptId == null) {
            return false;
        }

        DataScope dataScope = getMaxDataScope(user);

        switch (dataScope) {
            case ALL:
                return true;
            case CUSTOM:
                return customDepartments(user).contains(deptId);
            case DEPT:
                return deptId.equals(user.getDeptId());
            case DEPT_AND_CHILD:
                List<Long> deptIds = DeptDataScopeUtils.getChildDeptIds(user.getDeptId());
                return deptIds.contains(deptId);
            case SELF:
                return false;
            default:
                return false;
        }
    }
}
