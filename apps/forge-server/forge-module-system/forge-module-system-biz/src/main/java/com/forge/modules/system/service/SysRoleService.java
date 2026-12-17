package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;
import com.forge.modules.system.dto.role.RoleExport;
import com.forge.modules.system.dto.role.RoleQueryRequest;
import com.forge.modules.system.dto.role.RoleRequest;
import com.forge.modules.system.dto.role.RoleResponse;
import com.forge.modules.system.entity.SysRole;

import java.util.List;

/**
 * 角色服务接口
 *
 * @author standadmin
 */
public interface SysRoleService extends IService<SysRole> {

    /**
     * 分页查询角色
     */
    Page<RoleResponse> pageRoles(RoleQueryRequest request);

    /**
     * 获取所有角色
     */
    List<RoleResponse> getAllRoles();

    /**
     * 获取角色详情
     */
    RoleResponse getRoleDetail(Long id);

    /**
     * 新增角色
     */
    void addRole(RoleRequest request);

    /**
     * 更新共享角色，内置管理角色的定义仅平台管理员可维护。
     */
    void updateRole(RoleRequest request);

    /**
     * 删除角色
     */
    void deleteRole(Long id);

    /**
     * 批量删除角色
     */
    void deleteRoles(List<Long> ids);

    /**
     * 更新角色状态
     */
    void updateStatus(Long id, Integer status);

    /**
     * 获取角色菜单ID列表
     */
    List<Long> getRoleMenuIds(Long roleId);

    /**
     * 覆盖共享角色的菜单，内置管理角色限平台管理员操作。
     */
    void assignMenus(Long roleId, List<Long> menuIds);

    /**
     * 获取本操作租户内、符合当前用户数据范围的已关联用户 ID
     */
    List<Long> getUserIdsByRoleId(Long roleId);

    /**
     * 只覆盖当前可见范围内的角色成员。空列表仅移除可见成员，越界 ID 整批拒绝。
     */
    void assignUsers(Long roleId, List<Long> userIds);

    /**
     * 获取角色导出列表
     */
    List<RoleExport> getExportList(RoleQueryRequest request);
}
