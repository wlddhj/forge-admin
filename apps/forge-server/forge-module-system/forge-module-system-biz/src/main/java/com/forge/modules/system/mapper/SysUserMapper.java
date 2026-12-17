package com.forge.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.framework.mybatis.annotation.DataPermission;
import com.forge.modules.system.dto.user.MemberGrant;
import com.forge.modules.system.dto.user.PermissionSource;
import com.forge.modules.system.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Set;

/**
 * 用户 Mapper
 *
 * @author standadmin
 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {

    /**
     * 直接查询用户（不触发数据权限拦截器）
     * 用于 JWT 认证等场景，避免循环依赖。
     * 必须使用 resultMap 触发 EncryptTypeHandler 解密 phone/email，否则后续 updateById 会双重加密导致字段截断。
     */
    SysUser selectByUsernameSimple(@Param("tenantId") Long tenantId, @Param("username") String username);

    /**
     * 按 id 范围分批查询用户，触发 EncryptTypeHandler 解密 phone/email。
     * 用于启动时回填 phone_suffix / email_suffix 等需要明文的场景。
     */
    java.util.List<SysUser> selectUserRangeById(@Param("lastId") Long lastId, @Param("batchSize") int batchSize);

    /**
     * 按用户 ID 查询启用角色的编码，用于当前用户信息
     */
    List<String> selectRoleCodesByUserId(@Param("userId") Long userId);

    /**
     * 仅由启用角色和菜单返回用户的权限编码列表；menuIds 非空时仅统计套餐边界内的菜单（租户套餐过滤）；
     * excludeMenuIds 非空时排除未启用插件的菜单（插件启停过滤，PluginMenuFilter 提供）
     */
    List<String> selectPermissionCodesByUserId(@Param("userId") Long userId,
                                               @Param("menuIds") List<Long> menuIds,
                                               @Param("excludeMenuIds") List<Long> excludeMenuIds);

    /** 批量查询调用方已限定的成员和权限码，空套餐须在调用前排除。 */
    List<MemberGrant> selectMemberGrants(@Param("userIds") List<Long> userIds,
                                         @Param("permissions") Set<String> permissions,
                                         @Param("menuIds") Set<Long> menuIds,
                                         @Param("excludeMenuIds") Set<Long> excludeMenuIds);

    /** 列出用户绑定的全部未删除角色和菜单对应的权限来源，停用项仅用于解释，禁止据此授权。 */
    List<PermissionSource> selectPermissionSources(@Param("userId") Long userId);

    /**
     * 按用户 ID 查询已绑定的角色 ID，包含停用角色，仅用于管理回显或加载后筛选
     */
    List<Long> selectRoleIdsByUserId(@Param("userId") Long userId);

    /**
     * 根据用户ID查询角色名称列表
     */
    List<String> selectRoleNamesByUserId(@Param("userId") Long userId);

    /**
     * 分页查询用户列表（带数据权限过滤）
     *
     * @param page 分页参数
     * @param username 用户名（模糊查询）
     * @param nickname 昵称（模糊查询）
     * @param phone 手机号（模糊查询）
     * @param status 状态
     * @param deptId 部门ID
     * @param legacyOnly 为 true 时只查询历史类型 1
     * @return 用户分页列表
     */
    @DataPermission(userAlias = "u", deptAlias = "d")
    IPage<SysUser> selectUserPageWithPermission(
            Page<SysUser> page,
            @Param("username") String username,
            @Param("nickname") String nickname,
            @Param("phone") String phone,
            @Param("email") String email,
            @Param("status") Integer status,
            @Param("deptId") Long deptId,
            @Param("legacyOnly") Boolean legacyOnly
    );

    /**
     * 查询用户列表（带数据权限过滤）用于导出
     *
     * @param username 用户名（模糊查询）
     * @param nickname 昵称（模糊查询）
     * @param phone 手机号（模糊查询）
     * @param email 邮箱（模糊查询）
     * @param status 状态
     * @param deptId 部门ID
     * @param legacyOnly 为 true 时只查询历史类型 1
     * @return 用户列表
     */
    @DataPermission(userAlias = "u", deptAlias = "d")
    List<SysUser> selectUserListWithPermission(
            @Param("username") String username,
            @Param("nickname") String nickname,
            @Param("phone") String phone,
            @Param("email") String email,
            @Param("status") Integer status,
            @Param("deptId") Long deptId,
            @Param("legacyOnly") Boolean legacyOnly
    );

    /** 按列表的可见范围读取非空 ID 集合。管理写入在事务中加锁，认证及个人中心不走此入口。 */
    @DataPermission
    List<SysUser> selectManagedUsers(@Param("ids") List<Long> ids, @Param("lockRows") boolean lockRows);

    /**
     * 根据角色ID集合查询用户ID集合
     *
     * @param roleIds 角色ID集合
     * @return 用户ID集合
     */
    Set<Long> selectUserIdsByRoleIds(@Param("roleIds") Set<Long> roleIds);

    /**
     * 根据部门ID集合查询用户ID集合
     *
     * @param deptIds 部门ID集合
     * @return 用户ID集合
     */
    Set<Long> selectUserIdsByDeptIds(@Param("deptIds") Set<Long> deptIds);
}
