package com.forge.modules.system.service;

import cn.hutool.json.JSONUtil;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.web.annotation.OperationLog;
import com.forge.modules.system.entity.SysOperationLog;
import com.forge.modules.system.entity.SysRole;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysOperationLogMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * 在授权事务内追加 GRANT 差异日志，操作租户由租户拦截器填充。
 * 只允许授权属性和主键进入快照，不序列化用户实体、表单、密码或原始响应。
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
public class PermissionAudit {

    private final SysOperationLogMapper logs;
    private final AdminAccess access;

    /** 在实体被修改前提取账号授权属性，角色成员由独立差异记录描述。 */
    public static Map<String, Object> account(SysUser user) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("账户类型", user.getAccountType());
        fields.put("启用状态", user.getStatus());
        fields.put("部门ID", user.getDeptId());
        return fields;
    }

    /** 角色定义跨租户共享，自定义部门仅记录本次操作租户内的关系。 */
    public static Map<String, Object> definition(SysRole role, List<Long> departments) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("角色编码", role.getRoleCode());
        fields.put("启用状态", role.getStatus());
        fields.put("数据范围", role.getDataScope());
        fields.put("自定义部门ID", sorted(departments));
        return fields;
    }

    /** 创建租户时外层忽略租户插件。只在新建租户中写初始成员授权，不把初始密码写入操作日志。 */
    public void initialAdmin(SysUser user, Long roleId) {
        AdminAccess.requirePlatform();
        Long previous = TenantContextHolder.getTenantId();
        boolean ignore = TenantContextHolder.isIgnore();
        try {
            TenantContextHolder.setTenantId(user.getTenantId());
            TenantContextHolder.setIgnore(false);
            accountChange(user.getId(), Map.of(), account(user));
            if (roleId != null) membership(user.getId(), List.of(), List.of(roleId));
        } finally {
            TenantContextHolder.setTenantId(previous);
            TenantContextHolder.setIgnore(ignore);
        }
    }

    /** 记录账号新增、属性变更或删除。空快照表示账号当时不存在。 */
    public void accountChange(Long id, Map<String, Object> before, Map<String, Object> after) {
        change("用户", id, "账号", before, after);
    }

    /** 双向成员维护都按用户记账，仅保留实际增减的角色 ID。 */
    public void membership(Long userId, Collection<Long> before, Collection<Long> after) {
        bindings("用户", userId, "角色", before, after);
    }

    /** 记录套餐裁剪后真正保存的角色菜单增减。 */
    public void menus(Long roleId, List<Long> before, List<Long> after) {
        bindings("角色", roleId, "菜单", before, after);
    }

    /** 记录共享定义或当前租户自定义部门发生的变化。 */
    public void roleChange(Long id, Map<String, Object> before, Map<String, Object> after) {
        change("角色", id, "定义", before, after);
    }

    private static List<Long> sorted(Collection<Long> ids) {
        return ids == null ? List.of() : ids.stream().distinct().sorted().toList();
    }

    private void bindings(String subject, Long id, String field, Collection<Long> before, Collection<Long> after) {
        var oldIds = new TreeSet<>(sorted(before));
        var removed = new TreeSet<>(oldIds);
        var added = new TreeSet<>(sorted(after));
        removed.removeAll(added);
        added.removeAll(oldIds);
        if (removed.isEmpty() && added.isEmpty()) return;
        change(subject, id, field, Map.of("移除" + field + "ID", removed), Map.of("新增" + field + "ID", added));
    }

    private void change(String subject, Long id, String field, Map<String, Object> before, Map<String, Object> after) {
        if (Objects.equals(before, after)) return;
        access.tenant();
        var entry = new SysOperationLog();
        entry.setTitle("授权变更[" + subject + "#" + id + "] " + field);
        entry.setBusinessType(OperationLog.BusinessType.GRANT.name());
        entry.setOperatorId(UserContext.getCurrentUserId());
        entry.setOperatorName(UserContext.getCurrentUsername());
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            var request = attrs.getRequest();
            entry.setRequestMethod(request.getMethod());
            entry.setRequestUrl(request.getRequestURI());
            entry.setOperateIp(request.getRemoteAddr());
        }
        entry.setRequestParam(JSONUtil.toJsonStr(before));
        entry.setJsonResult(JSONUtil.toJsonStr(after));
        entry.setStatus(1);
        entry.setOperateTime(LocalDateTime.now());
        // 切面的请求日志可独立记录失败。实际授权和变更审计必须一起提交或一起回滚。
        if (logs.insert(entry) != 1) throw new BusinessException("授权变更记录保存失败");
    }
}
