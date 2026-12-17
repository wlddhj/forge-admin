package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.IService;
import com.forge.modules.system.dto.user.*;
import com.forge.modules.system.entity.SysUser;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;
import java.util.Set;

/**
 * 用户服务接口
 *
 * @author standadmin
 */
public interface SysUserService extends IService<SysUser> {

    /**
     * 根据用户名查询用户
     */
    SysUser getByUsername(Long tenantId, String username);

    /**
     * 分页查询用户
     */
    Page<UserResponse> pageUsers(UserQueryRequest request);

    /**
     * 获取当前管理范围内的用户详情，越界与不存在均返回 404
     */
    UserResponse getUserDetail(Long id);

    /**
     * 在操作租户内新增用户，默认类型 0，校验拟分配角色。
     */
    void addUser(UserRequest request);

    /**
     * 更新当前租户的用户。省略账户类型时保留原值，变更类型须有平台身份。
     */
    void updateUser(UserRequest request);

    /**
     * 删除用户
     */
    void deleteUser(Long id);

    /**
     * 批量删除前先校验每个目标的租户和管理身份，有任一无权用户则整批拒绝。
     */
    void deleteUsers(List<Long> ids);

    /**
     * 更新用户状态
     */
    void updateStatus(Long id, Integer status);

    /**
     * 重置密码（返回随机生成的明文密码，仅本次展示）
     */
    String resetPassword(Long id);

    /**
     * 解锁用户（清除登录失败计数和锁定标记）
     */
    void unlock(Long id);

    /**
     * 获取用户权限
     */
    List<SimpleGrantedAuthority> getUserPermissions(Long userId);

    /**
     * 获取用户权限（复用已加载的用户实体）
     *
     * 套餐过滤直接使用入参 user 判断账户类型与租户，
     * 消除按 userId 重载内部 tenantIgnoringGetUser 的重复用户查询。
     * 认证缓存 miss 路径专用。
     */
    List<SimpleGrantedAuthority> getUserPermissions(SysUser user);

    /**
     * 获取用户角色编码列表
     */
    List<String> getUserRoleCodes(Long userId);

    /**
     * 获取用户权限编码列表
     */
    List<String> getUserPermissionCodes(Long userId);

    /**
     * 获取用户权限编码列表（复用已加载的用户实体，见 getUserPermissions(SysUser)）
     */
    List<String> getUserPermissionCodes(SysUser user);

    /**
     * 获取当前登录用户
     */
    SysUser getCurrentUser();

    /**
     * 更新个人资料
     */
    void updateProfile(UserProfileRequest request);

    /**
     * 修改密码
     */
    void updatePassword(UserPasswordRequest request);

    /**
     * 首次登录强制改密（不走 token 鉴权，使用用户名 + 旧密码鉴权）。
     * 仅当用户的 firstLogin=1 时允许调用，改密成功后清除该标记。
     *
     * @param tenantId 租户 ID（多租户模式由 Controller 从 request.tenantCode 解析；单租户模式传 1）
     * @param request  请求体（username / oldPassword / newPassword / tenantCode）
     */
    void firstLoginChangePassword(Long tenantId, com.forge.modules.system.auth.dto.FirstLoginChangePasswordRequest request);

    /**
     * 更新头像
     */
    void updateAvatar(UserAvatarRequest request);

    /**
     * 获取用户导出列表
     */
    List<UserExport> getExportList(UserQueryRequest request);

    /**
     * 导入用户
     *
     * @param importUsers    导入的用户数据列表
     * @param updateSupport  是否更新已存在的用户
     * @return 导入结果
     */
    UserImportResultDTO importUsers(List<UserImportDTO> importUsers, boolean updateSupport);

    /** 按用户列表数据范围返回启用用户的 ID 和昵称，供选人控件使用。 */
    List<UserSimpleResponse> getAllUsersSimple();

    /** 仅供业务模块选人，权限集合只含本次查询要求的有效权限码，不对前端暴露。 */
    record MemberPermissions(Long id, String nickname, Set<String> permissions) {}

    /** 按当前数据范围批量查询启用成员对指定权限的授权，套餐和插件边界与登录一致。 */
    List<MemberPermissions> visibleMemberPermissions(Set<String> permissions);

    /**
     * 获取管理范围内的用户角色 ID 列表（分配角色回显用）
     */
    List<Long> getUserRoleIds(Long userId);

    /**
     * 覆盖用户角色。校验当前账户和目标角色权限，提交后失效认证及菜单缓存。
     */
    void assignUserRoles(Long userId, List<Long> roleIds);

    /**
     * 批量覆盖角色。所有用户与目标角色通过校验后才开始替换。
     */
    void batchAssignUserRoles(UserRoleAssignRequest request);
}
