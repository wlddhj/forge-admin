package com.forge.common.utils;

import com.forge.common.enumeration.DataScope;
import lombok.Data;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户上下文信息
 *
 * 借鉴 shi9-boot 的 LoginUser 设计，支持数据权限缓存
 *
 * @author standadmin
 */
@Data
public class UserContext {

    /** 租户创建时绑定的内置角色。角色名、用户名、数据范围均不能代替此编码。 */
    public static final String TENANT_ADMIN_ROLE = "TENANT_ADMIN";

    private Long userId;
    private String username;
    private String nickname;
    private Long deptId;
    private String deptName;

    /**
     * 租户ID
     */
    private Long tenantId;

    /**
     * 账户类型。0 为角色授权账户，1 为历史管理员，2 为平台超管。
     */
    private Integer accountType;

    /**
     * 最大数据权限范围
     */
    private DataScope maxDataScope;

    /**
     * 当前账号所属租户的有效角色和数据范围，不含停用、已删除角色
     */
    private List<DataScopeRoleInfo> roles;

    /**
     * 上下文缓存（避免重复计算数据权限）
     * 借鉴 shi9-boot 的 context 设计
     */
    private Map<String, Object> contextCache;

    private static final ThreadLocal<UserContext> CONTEXT = new ThreadLocal<>();

    public static void set(UserContext context) {
        CONTEXT.set(context);
    }

    public static UserContext get() {
        return CONTEXT.get();
    }

    public static void clear() {
        CONTEXT.remove();
    }

    public static Long getCurrentUserId() {
        UserContext context = get();
        return context != null ? context.getUserId() : null;
    }

    public static String getCurrentUsername() {
        UserContext context = get();
        return context != null ? context.getUsername() : null;
    }

    /** 仅用持久化的账户类型识别平台超管。供尚未建立用户上下文的认证和后台任务使用。 */
    public static boolean isPlatformAccount(Integer type) {
        return Integer.valueOf(2).equals(type);
    }

    /** 平台身份允许选择业务租户，不能通过绑定 SUPER_ADMIN 角色获得。 */
    public boolean isPlatformAdmin() {
        return isPlatformAccount(accountType);
    }

    /** 历史类型 1 的兼容判断。仅供原有豁免点保留既有范围，不用于新增授权。 */
    public boolean isLegacyAdmin() {
        return Integer.valueOf(1).equals(accountType);
    }

    /** 按有效角色编码匹配，忽略大小写。角色集合或编码缺失时拒绝。 */
    public boolean hasRole(String code) {
        return code != null && !code.isBlank() && roles != null && roles.stream()
                .anyMatch(role -> role != null && code.equalsIgnoreCase(role.getRoleCode()));
    }

    /** 租户内管理身份。类型 1 兼容存量管理员，平台账号即使绑定租户角色也保持平台身份。 */
    public boolean isTenantAdmin() {
        return isLegacyAdmin() || (Integer.valueOf(0).equals(accountType) && hasRole(TENANT_ADMIN_ROLE));
    }

    /** 任一管理身份。调用方仍需校验操作权限、当前租户及资源归属。 */
    public boolean isAdmin() {
        return isPlatformAdmin() || isTenantAdmin();
    }

    /** 是否由有效角色授予全部数据范围。仅作用于租户内的数据过滤，不改变身份或资源归属。 */
    public boolean hasAllDataScope() {
        return maxDataScope == DataScope.ALL;
    }

    /**
     * 从上下文缓存获取数据（借鉴 shi9-boot）
     *
     * @param key 缓存键
     * @param type 目标类型
     * @return 缓存的值，不存在返回 null
     */
    public <T> T getContext(String key, Class<T> type) {
        if (contextCache == null) {
            return null;
        }
        Object value = contextCache.get(key);
        return value != null ? type.cast(value) : null;
    }

    /**
     * 设置上下文缓存
     *
     * @param key 缓存键
     * @param value 缓存值
     */
    public void setContext(String key, Object value) {
        if (contextCache == null) {
            contextCache = new HashMap<>();
        }
        contextCache.put(key, value);
    }

    /**
     * 角色数据权限信息
     */
    @Data
    public static class DataScopeRoleInfo {
        private Long roleId;
        private String roleCode;
        private DataScope dataScope;
        private List<Long> deptIds;
    }
}
