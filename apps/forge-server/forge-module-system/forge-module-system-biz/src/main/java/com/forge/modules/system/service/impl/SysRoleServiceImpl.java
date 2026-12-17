package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.common.utils.UserContext;
import com.forge.modules.system.dto.role.RoleExport;
import com.forge.modules.system.dto.role.RoleQueryRequest;
import com.forge.modules.system.dto.role.RoleRequest;
import com.forge.modules.system.dto.role.RoleResponse;
import com.forge.modules.system.entity.SysRole;
import com.forge.modules.system.entity.SysRoleDept;
import com.forge.modules.system.entity.SysRoleMenu;
import com.forge.modules.system.entity.SysUserRole;
import com.forge.modules.system.mapper.SysRoleDeptMapper;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysRoleMenuMapper;
import com.forge.modules.system.mapper.SysUserRoleMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.PermissionAudit;
import com.forge.modules.system.service.SysMenuService;
import com.forge.modules.system.service.SysRoleService;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 角色服务实现
 *
 * @author standadmin
 */
@Service
@RequiredArgsConstructor
public class SysRoleServiceImpl extends ServiceImpl<SysRoleMapper, SysRole> implements SysRoleService {

    private final SysRoleMapper sysRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysRoleDeptMapper sysRoleDeptMapper;
    private final PermissionAudit audit;
    private final SysMenuService sysMenuService;
    private final UserAuthCacheService userAuthCacheService;
    private final AdminAccess adminAccess;

    @Override
    public Page<RoleResponse> pageRoles(RoleQueryRequest request) {
        Page<SysRole> page = new Page<>(request.getPageNum(), request.getPageSize());

        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(request.getRoleName()), SysRole::getRoleName, request.getRoleName())
                .like(StrUtil.isNotBlank(request.getRoleCode()), SysRole::getRoleCode, request.getRoleCode())
                .eq(request.getStatus() != null, SysRole::getStatus, request.getStatus())
                .orderByAsc(SysRole::getSortOrder);

        Page<SysRole> rolePage = sysRoleMapper.selectPage(page, wrapper);

        Page<RoleResponse> responsePage = new Page<>();
        responsePage.setCurrent(rolePage.getCurrent());
        responsePage.setSize(rolePage.getSize());
        responsePage.setTotal(rolePage.getTotal());
        responsePage.setRecords(rolePage.getRecords().stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList()));

        return responsePage;
    }

    @Override
    public List<RoleResponse> getAllRoles() {
        return lambdaQuery().eq(SysRole::getStatus, 1)
                .orderByAsc(SysRole::getSortOrder)
                .list()
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    @Override
    public RoleResponse getRoleDetail(Long id) {
        SysRole role = getById(id);
        if (role == null) {
            throw new BusinessException("角色不存在");
        }
        return convertToResponse(role);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addRole(RoleRequest request) {
        AdminAccess.checkDefinition(request.getRoleCode());
        // 检查角色编码是否存在
        if (lambdaQuery().eq(SysRole::getRoleCode, request.getRoleCode()).exists()) {
            throw new BusinessException(ResultCode.ROLE_EXISTS);
        }

        SysRole role = new SysRole();
        BeanUtil.copyProperties(request, role);
        save(role);

        // 保存自定义数据权限的部门关联
        if ("2".equals(request.getDataScope()) && request.getDeptIds() != null && !request.getDeptIds().isEmpty()) {
            saveRoleDepts(role.getId(), request.getDeptIds());
        }
        audit.roleChange(role.getId(), Map.of(), snapshot(role));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateRole(RoleRequest request) {
        SysRole role = lockRole(request.getId());
        var before = snapshot(role);

        // 定义和角色菜单跨租户共享。修改前同时校验原编码和拟写入的编码。
        AdminAccess.checkDefinition(role.getRoleCode());
        AdminAccess.checkDefinition(request.getRoleCode());
        // 固定角色只能修改部分字段
        if (role.getIsFixed() != null && role.getIsFixed() == 1) {
            // 固定角色只能修改：数据权限、状态、描述
            if (request.getDataScope() != null) role.setDataScope(request.getDataScope());
            if (request.getStatus() != null) role.setStatus(request.getStatus());
            role.setDescription(request.getDescription());
        } else {
            // 非固定角色可以修改所有字段
            // 检查角色编码是否重复
            if (!role.getRoleCode().equals(request.getRoleCode())) {
                if (lambdaQuery().eq(SysRole::getRoleCode, request.getRoleCode()).exists()) {
                    throw new BusinessException(ResultCode.ROLE_EXISTS);
                }
            }
            BeanUtil.copyProperties(request, role, "dataScope", "status");
            if (request.getDataScope() != null) role.setDataScope(request.getDataScope());
            if (request.getStatus() != null) role.setStatus(request.getStatus());
        }

        updateById(role);

        // 更新自定义数据权限的部门关联
        sysRoleDeptMapper.deleteByRoleId(role.getId());
        if ("2".equals(request.getDataScope()) && request.getDeptIds() != null && !request.getDeptIds().isEmpty()) {
            saveRoleDepts(role.getId(), request.getDeptIds());
        }
        audit.roleChange(role.getId(), before, snapshot(role));
        // 角色（数据权限）变更影响所有持有该角色的用户，全量失效认证缓存（提交后生效）
        userAuthCacheService.evictAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        deleteRoles(List.of(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRoles(List<Long> ids) {
        for (Long id : ids.stream().distinct().sorted().toList()) {
            var role = lockRole(id);
            AdminAccess.checkDefinition(role.getRoleCode());
            audit.roleChange(id, snapshot(role), Map.of());
            audit.menus(id, getRoleMenuIds(id), List.of());
            removeById(id);
            sysRoleMenuMapper.deleteByRoleId(id);
        }
        userAuthCacheService.evictAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        SysRole role = lockRole(id);
        AdminAccess.checkDefinition(role.getRoleCode());
        var before = snapshot(role);
        role.setStatus(status);
        updateById(role);
        audit.roleChange(id, before, snapshot(role));
        // 角色启停影响权限码与数据权限，全量失效（提交后生效）
        userAuthCacheService.evictAll();
    }

    @Override
    public List<Long> getRoleMenuIds(Long roleId) {
        return sysRoleMenuMapper.selectList(
                new LambdaQueryWrapper<SysRoleMenu>().eq(SysRoleMenu::getRoleId, roleId)
        ).stream().map(SysRoleMenu::getMenuId).collect(Collectors.toList());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(value = "menu", allEntries = true)
    public void assignMenus(Long roleId, List<Long> menuIds) {
        AdminAccess.checkDefinition(lockRole(roleId).getRoleCode());
        var before = getRoleMenuIds(roleId);
        // 非平台超管只能保存租户套餐边界内的菜单，越界部分静默剔除（allowed 含祖先目录，不影响正常父目录勾选）
        UserContext userContext = UserContext.get();
        if (userContext == null || !userContext.isPlatformAdmin()) {
            Set<Long> allowedMenuIds = sysMenuService.getPackageAllowedMenuIds(
                    userContext == null ? null : userContext.getTenantId());
            if (menuIds == null || allowedMenuIds.isEmpty()) {
                menuIds = new ArrayList<>();
            } else {
                menuIds = menuIds.stream()
                        .filter(allowedMenuIds::contains)
                        .collect(Collectors.toList());
            }
        }

        // 删除原有菜单关联
        sysRoleMenuMapper.deleteByRoleId(roleId);

        // 保存新的菜单关联
        if (menuIds != null && !menuIds.isEmpty()) {
            List<SysRoleMenu> roleMenus = menuIds.stream()
                    .map(menuId -> {
                        SysRoleMenu roleMenu = new SysRoleMenu();
                        roleMenu.setRoleId(roleId);
                        roleMenu.setMenuId(menuId);
                        return roleMenu;
                    })
                    .collect(Collectors.toList());
            sysRoleMenuMapper.batchInsert(roleMenus);
        }
        audit.menus(roleId, before, menuIds);
        // 菜单授权变更影响权限码，全量失效（提交后生效）
        userAuthCacheService.evictAll();
    }

    @Override
    public List<Long> getUserIdsByRoleId(Long roleId) {
        adminAccess.tenant();
        return sysUserRoleMapper.selectVisibleMemberIds(roleId, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignUsers(Long roleId, List<Long> userIds) {
        // 同角色的覆盖操作串行执行。锁住可见成员，防止依据过期的成员快照误撤权。
        lockRole(roleId);
        adminAccess.checkGrants(List.of(roleId));
        if (userIds == null || userIds.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(400, "无效的成员列表");
        }
        var previous = new HashSet<>(sysUserRoleMapper.selectVisibleMemberIds(roleId, true));
        var requested = new HashSet<>(userIds);
        var added = requested.stream().filter(id -> !previous.contains(id)).sorted().toList();
        var removed = previous.stream().filter(id -> !requested.contains(id)).sorted().toList();
        if (added.isEmpty() && removed.isEmpty()) return;
        var changed = new ArrayList<>(added);
        changed.addAll(removed);
        adminAccess.checkUsers(adminAccess.managedUsers(changed, true));

        // 仅删除实际取消勾选的可见成员。其他部门和租户的绑定不能被空列表清除。
        if (!removed.isEmpty()) {
            sysUserRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>()
                    .eq(SysUserRole::getRoleId, roleId).in(SysUserRole::getUserId, removed));
            removed.forEach(id -> audit.membership(id, List.of(roleId), List.of()));
        }
        if (!added.isEmpty()) {
            sysUserRoleMapper.batchInsert(added.stream().map(id -> {
                var member = new SysUserRole();
                member.setUserId(id);
                member.setRoleId(roleId);
                return member;
            }).toList());
            added.forEach(id -> audit.membership(id, List.of(), List.of(roleId)));
        }
        userAuthCacheService.evictAll();
    }

    /** 修改共享定义和授权前读取真实角色并加锁，不信任客户端提供的编码。 */
    private SysRole lockRole(Long roleId) {
        adminAccess.tenant();
        var role = sysRoleMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getId, roleId).last("FOR UPDATE"));
        if (role == null) throw new BusinessException("角色不存在");
        return role;
    }

    private Map<String, Object> snapshot(SysRole role) {
        return PermissionAudit.definition(role, "2".equals(role.getDataScope())
                ? sysRoleDeptMapper.selectDeptIdsByRoleId(role.getId()) : List.of());
    }

    private RoleResponse convertToResponse(SysRole role) {
        RoleResponse response = new RoleResponse();
        BeanUtil.copyProperties(role, response);
        // 查询自定义数据权限的部门列表
        if ("2".equals(role.getDataScope())) {
            response.setDeptIds(sysRoleDeptMapper.selectDeptIdsByRoleId(role.getId()));
        }
        return response;
    }

    /**
     * 保存角色部门关联
     *
     * @param roleId  角色ID
     * @param deptIds 部门ID列表
     */
    private void saveRoleDepts(Long roleId, List<Long> deptIds) {
        adminAccess.checkDepartments(deptIds);
        List<SysRoleDept> roleDepts = deptIds.stream()
                .map(deptId -> {
                    SysRoleDept roleDept = new SysRoleDept();
                    roleDept.setRoleId(roleId);
                    roleDept.setDeptId(deptId);
                    return roleDept;
                })
                .collect(Collectors.toList());
        sysRoleDeptMapper.batchInsert(roleDepts);
    }

    @Override
    public List<RoleExport> getExportList(RoleQueryRequest request) {
        LambdaQueryWrapper<SysRole> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(StrUtil.isNotBlank(request.getRoleName()), SysRole::getRoleName, request.getRoleName())
                .like(StrUtil.isNotBlank(request.getRoleCode()), SysRole::getRoleCode, request.getRoleCode())
                .eq(request.getStatus() != null, SysRole::getStatus, request.getStatus())
                .orderByAsc(SysRole::getSortOrder);

        List<SysRole> roles = list(wrapper);

        return roles.stream().map(role -> {
            RoleExport export = new RoleExport();
            export.setRoleName(role.getRoleName());
            export.setRoleCode(role.getRoleCode());
            export.setDescription(role.getDescription());
            export.setStatus(role.getStatus() == 1 ? "启用" : "禁用");
            export.setCreateTime(role.getCreateTime());
            return export;
        }).collect(Collectors.toList());
    }
}
