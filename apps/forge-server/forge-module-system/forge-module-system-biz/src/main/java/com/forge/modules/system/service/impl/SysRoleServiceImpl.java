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
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.entity.SysUserRole;
import com.forge.modules.system.mapper.SysRoleDeptMapper;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysRoleMenuMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.mapper.SysUserRoleMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.SysRoleService;
import com.forge.modules.system.service.UserAuthCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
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
    private final SysUserMapper sysUserMapper;
    private final com.forge.modules.system.service.SysMenuService sysMenuService;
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
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateRole(RoleRequest request) {
        SysRole role = getById(request.getId());
        if (role == null) {
            throw new BusinessException("角色不存在");
        }

        // 定义和角色菜单跨租户共享。修改前同时校验原编码和拟写入的编码。
        AdminAccess.checkDefinition(role.getRoleCode());
        AdminAccess.checkDefinition(request.getRoleCode());
        // 固定角色只能修改部分字段
        if (role.getIsFixed() != null && role.getIsFixed() == 1) {
            // 固定角色只能修改：数据权限、状态、描述
            role.setDataScope(request.getDataScope());
            role.setStatus(request.getStatus());
            role.setDescription(request.getDescription());
        } else {
            // 非固定角色可以修改所有字段
            // 检查角色编码是否重复
            if (!role.getRoleCode().equals(request.getRoleCode())) {
                if (lambdaQuery().eq(SysRole::getRoleCode, request.getRoleCode()).exists()) {
                    throw new BusinessException(ResultCode.ROLE_EXISTS);
                }
            }
            BeanUtil.copyProperties(request, role);
        }

        updateById(role);

        // 更新自定义数据权限的部门关联
        sysRoleDeptMapper.deleteByRoleId(role.getId());
        if ("2".equals(request.getDataScope()) && request.getDeptIds() != null && !request.getDeptIds().isEmpty()) {
            saveRoleDepts(role.getId(), request.getDeptIds());
        }
        // 角色（数据权限）变更影响所有持有该角色的用户，全量失效认证缓存（提交后生效）
        userAuthCacheService.evictAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        checkRoleDefinition(id);
        removeById(id);
        sysRoleMenuMapper.deleteByRoleId(id);
        userAuthCacheService.evictAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRoles(List<Long> ids) {
        ids.forEach(this::checkRoleDefinition);
        removeByIds(ids);
        ids.forEach(sysRoleMenuMapper::deleteByRoleId);
        userAuthCacheService.evictAll();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        SysRole role = getById(id);
        if (role == null) {
            throw new BusinessException("角色不存在");
        }
        AdminAccess.checkDefinition(role.getRoleCode());
        role.setStatus(status);
        updateById(role);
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
        checkRoleDefinition(roleId);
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
        // 菜单授权变更影响权限码，全量失效（提交后生效）
        userAuthCacheService.evictAll();
    }

    @Override
    public List<Long> getUserIdsByRoleId(Long roleId) {
        return sysUserRoleMapper.selectUserIdsByRoleId(roleId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignUsers(Long roleId, List<Long> userIds) {
        adminAccess.checkGrants(List.of(roleId));
        List<Long> distinctUserIds = userIds == null ? List.of() : userIds.stream().distinct().toList();
        if (!distinctUserIds.isEmpty()) {
            List<SysUser> users = sysUserMapper.selectByIds(distinctUserIds);
            if (users.size() != distinctUserIds.size()) {
                throw new BusinessException(ResultCode.USER_NOT_FOUND);
            }
            adminAccess.checkUsers(users);
        }
        // 空集也会撤销成员。覆盖写入前把即将移除的用户纳入同样的保护范围。
        Set<Long> retained = Set.copyOf(distinctUserIds);
        var removed = sysUserRoleMapper.selectUserIdsByRoleId(roleId).stream()
                .filter(id -> !retained.contains(id)).toList();
        if (!removed.isEmpty()) adminAccess.checkUsers(sysUserMapper.selectByIds(removed));

        // 覆盖式重写关联（空集=清空该角色全部用户）
        sysUserRoleMapper.deleteByRoleId(roleId);
        if (!distinctUserIds.isEmpty()) {
            List<SysUserRole> userRoles = distinctUserIds.stream().map(userId -> {
                SysUserRole userRole = new SysUserRole();
                userRole.setUserId(userId);
                userRole.setRoleId(roleId);
                return userRole;
            }).collect(Collectors.toList());
            sysUserRoleMapper.batchInsert(userRoles);
        }
        // 覆盖式重写会移除旧持有者的角色绑定（无法穷举旧持有者），全量失效（提交后生效）
        userAuthCacheService.evictAll();
    }

    /** 写共享配置前读取真实角色，不能信任客户端提供的编码。 */
    private void checkRoleDefinition(Long roleId) {
        SysRole role = getById(roleId);
        if (role == null) throw new BusinessException("角色不存在");
        AdminAccess.checkDefinition(role.getRoleCode());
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
