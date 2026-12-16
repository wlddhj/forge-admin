package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.enumeration.DataScope;
import com.forge.common.exception.BusinessException;
import com.forge.common.permission.DeptDataPermissionRule;
import com.forge.common.utils.DeptDataScopeUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.aspect.DataPermissionAnnotationInterceptor;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.mybatis.permission.DataPermissionContextHolder;
import com.forge.framework.mybatis.permission.DataPermissionRuleFactoryImpl;
import com.forge.framework.mybatis.permission.DataPermissionRuleHandler;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.system.controller.admin.SysTenantController;
import com.forge.modules.system.dto.user.UserRequest;
import com.forge.modules.system.dto.user.UserRoleAssignRequest;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysPositionMapper;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.mapper.SysUserRoleMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.UserAuthCacheService;
import com.forge.modules.system.service.impl.SysRoleServiceImpl;
import com.forge.modules.system.service.impl.SysUserServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

/** 在独立 H2 库运行真实角色、权限 SQL 和租户拦截器，验证管理授权的两个写入方向。 */
class AdminAccessTest {

    private final TenantProperties tenants = new TenantProperties();
    private final UserContext actor = new UserContext();
    private JdbcTemplate jdbc;
    private AdminAccess access;
    private SysRoleMapper roles;
    private SysUserMapper users;
    private SysPositionMapper positions;
    private SysUserRoleMapper assignments;

    @BeforeEach
    void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        // 角色及其菜单全局共享，只有成员绑定随操作租户切换。
        jdbc.execute("""
                CREATE TABLE sys_role (id BIGINT PRIMARY KEY, role_code VARCHAR(50), role_name VARCHAR(50),
                    description VARCHAR(255), is_fixed TINYINT, status TINYINT, sort_order INT, data_scope VARCHAR(64),
                    create_time TIMESTAMP, update_time TIMESTAMP, deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_user_role (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT, user_id BIGINT, role_id BIGINT);
                CREATE TABLE sys_role_menu (role_id BIGINT, menu_id BIGINT);
                CREATE TABLE sys_menu (id BIGINT PRIMARY KEY, permission VARCHAR(100), status TINYINT, deleted TINYINT);
                INSERT INTO sys_role(id,role_code,status,data_scope) VALUES
                    (1,'SUPER_ADMIN',1,'1'),(3,'TENANT_ADMIN',1,'1'),(5,'EMPLOYEE',1,'5');
                INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES (1,11,3),(1,12,5),(2,22,3);
                INSERT INTO sys_role_menu VALUES (3,6),(3,7);
                INSERT INTO sys_menu VALUES (6,'ai:agent:query',1,0),(7,'hidden',0,0);
                """);
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("sys_role", "sys_menu", "sys_role_menu"));
        var rules = new DataPermissionRuleFactoryImpl(List.of(new DeptDataPermissionRule(tenants)));
        var plugin = new MybatisPlusConfig(new DataPermissionRuleHandler(rules)).mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/system/SysUserMapper.xml"),
                new ClassPathResource("mapper/system/SysRoleMapper.xml"),
                new ClassPathResource("mapper/system/SysPositionMapper.xml"),
                new ClassPathResource("mapper/system/SysUserRoleMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        users = withPermissions(session.getMapper(SysUserMapper.class));
        positions = withPermissions(session.getMapper(SysPositionMapper.class));
        roles = session.getMapper(SysRoleMapper.class);
        assignments = session.getMapper(SysUserRoleMapper.class);
        access = new AdminAccess(tenants, roles, assignments);
        actor.setTenantId(1L);
        actor.setUserId(12L);
        actor.setAccountType(0);
        UserContext.set(actor);
        TenantContextHolder.setTenantId(1L);
    }

    /** 以实际注解切面包裹 Mapper，避免手动压栈掩盖查询漏标或切面未生效。 */
    private static <T> T withPermissions(T mapper) {
        var proxy = new AspectJProxyFactory(mapper);
        proxy.addAspect(new DataPermissionAnnotationInterceptor());
        return proxy.getProxy();
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        DeptDataScopeUtils.clearCache();
        DataPermissionContextHolder.clear();
        jdbc.execute("SHUTDOWN");
    }

    private static void denied(Executable action) {
        assertEquals(403, assertThrows(BusinessException.class, action).getCode());
    }

    private static SysUser account(long id, long tenant, int type) {
        var user = new SysUser();
        user.setId(id);
        user.setTenantId(tenant);
        user.setAccountType(type);
        return user;
    }

    @Test
    void annotatedListsCountsAndExportsApplyRealScopeWithinTenant() {
        jdbc.execute("""
                CREATE TABLE sys_dept (id BIGINT PRIMARY KEY, tenant_id BIGINT);
                CREATE TABLE sys_user (id BIGINT PRIMARY KEY, tenant_id BIGINT, dept_id BIGINT, username VARCHAR(50),
                    nickname VARCHAR(50), phone VARCHAR(50), email VARCHAR(50), avatar VARCHAR(50), position_id BIGINT,
                    account_type TINYINT, status TINYINT, last_login_time TIMESTAMP, last_login_ip VARCHAR(50),
                    password_error_count INT, lock_time TIMESTAMP, create_time TIMESTAMP, update_time TIMESTAMP,
                    deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_position (id BIGINT PRIMARY KEY, tenant_id BIGINT, dept_id BIGINT, position_name VARCHAR(50),
                    position_code VARCHAR(50), sort_order INT, status TINYINT, create_time TIMESTAMP, update_time TIMESTAMP,
                    deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_user_position (tenant_id BIGINT, user_id BIGINT, position_id BIGINT);
                INSERT INTO sys_dept VALUES (5,1),(6,1),(7,1),(8,2);
                INSERT INTO sys_user(id,tenant_id,dept_id) VALUES (11,1,5),(12,1,5),(13,1,6),(14,1,7),(22,2,8);
                INSERT INTO sys_position(id,tenant_id,dept_id) VALUES (12,1,6),(91,1,5),(92,2,8);
                INSERT INTO sys_user_position VALUES (1,12,91),(2,12,12);
                """);
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        actor.setRoles(List.of(role));
        assertUsers();
        actor.setMaxDataScope(DataScope.SELF);
        assertUsers(12L);
        var page = positions.selectPositionPageWithPermission(new Page<>(1, 10), null, null, null, null);
        assertEquals(1, page.getTotal());
        assertEquals(91L, page.getRecords().getFirst().getId());
        assertEquals(91L, positions.selectPositionListWithPermission(null, null, null, null).getFirst().getId());
        actor.setDeptId(5L);
        actor.setMaxDataScope(DataScope.DEPT);
        assertUsers(11L, 12L);
        DeptDataScopeUtils.buildDeptTreeCache(List.of(new DeptDataScopeUtils.DeptInfo(5L, 0L, "0"),
                new DeptDataScopeUtils.DeptInfo(6L, 5L, "0,5")));
        actor.setMaxDataScope(DataScope.DEPT_AND_CHILD);
        assertUsers(11L, 12L, 13L);
        actor.setMaxDataScope(DataScope.CUSTOM);
        role.setDataScope(DataScope.CUSTOM);
        assertUsers();
        role.setDeptIds(List.of(6L, 7L));
        assertUsers(13L, 14L);
        actor.setRoles(List.of());
        actor.setMaxDataScope(DataScope.ALL);
        assertUsers(11L, 12L, 13L, 14L);
        TenantContextHolder.setTenantId(2L);
        assertUsers();
        actor.setAccountType(2);
        assertUsers(22L);
        UserContext.clear();
        assertUsers();
    }

    private void assertUsers(Long... expected) {
        var page = users.selectUserPageWithPermission(new Page<>(1, 10), null, null, null, null, null, null);
        assertEquals(expected.length, page.getTotal());
        assertEquals(List.of(expected), page.getRecords().stream().map(SysUser::getId).sorted().toList());
        var exported = users.selectUserListWithPermission(null, null, null, null, null, null);
        assertEquals(List.of(expected), exported.stream().map(SysUser::getId).sorted().toList());
        assertEquals(0, DataPermissionContextHolder.size());
    }

    @Test
    void permissionsAndWorkflowRolesRequireAnActiveRoleInCurrentTenant() {
        assertEquals(List.of("TENANT_ADMIN"), users.selectRoleCodesByUserId(11L));
        assertEquals(List.of("ai:agent:query"), users.selectPermissionCodesByUserId(11L, null, null));
        assertTrue(users.selectPermissionCodesByUserId(22L, null, null).isEmpty());
        assertTrue(roles.selectRolesByUserId(22L).isEmpty());
        jdbc.update("UPDATE sys_role SET status=0 WHERE id=3");
        assertTrue(users.selectRoleCodesByUserId(11L).isEmpty());
        assertTrue(users.selectPermissionCodesByUserId(11L, null, null).isEmpty());
        assertTrue(roles.selectRolesByUserId(11L).isEmpty());
        assertEquals(List.of(3L), users.selectRoleIdsByUserId(11L));
        jdbc.update("UPDATE sys_role SET status=1,deleted=1 WHERE id=3");
        assertTrue(users.selectPermissionCodesByUserId(11L, null, null).isEmpty());
    }

    /** 只替换无关的用户资料读取，授权、角色关联写入和查询执行真实实现。 */
    private SysUserServiceImpl userService(UserAuthCacheService cache) {
        return spy(new SysUserServiceImpl(users, assignments, null, null, null, null, null, null, null,
                null, null, null, Optional.empty(), null, cache, access));
    }

    @Test
    void accountAndRoleAssignmentAreCheckedBeforeAnyBindingsAreReplaced() {
        var cache = mock(UserAuthCacheService.class);
        var service = userService(cache);
        var roleService = new SysRoleServiceImpl(roles, null, assignments, null, users, null, cache, access);
        var member = account(12, 1, 0);
        doReturn(member).when(service).getById(12L);
        doReturn(List.of(member)).when(service).listByIds(List.of(12L));
        var request = new UserRequest();
        request.setId(12L);
        request.setAccountType(2);
        denied(() -> service.addUser(request));
        denied(() -> service.updateUser(request));
        denied(() -> service.assignUserRoles(12L, List.of(3L)));
        var batch = new UserRoleAssignRequest();
        batch.setUserIds(List.of(12L));
        batch.setRoleIds(List.of(1L));
        denied(() -> service.batchAssignUserRoles(batch));
        denied(() -> roleService.assignUsers(3L, List.of()));
        assertEquals(List.of(5L), users.selectRoleIdsByUserId(12L));
        assertEquals(List.of(3L), users.selectRoleIdsByUserId(11L));
        denied(() -> access.checkUsers(List.of(member, account(11, 1, 0))));
    }

    @Test
    void grantAndRevokeRefreshOnlyTheTargetUserAndRespectTenant() {
        var cache = mock(UserAuthCacheService.class);
        var service = userService(cache);
        var target = account(12, 1, 0);
        target.setUsername("member");
        doReturn(target).when(service).getById(12L);
        actor.setUserId(11L);
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        actor.setRoles(List.of(role));

        service.assignUserRoles(12L, List.of(3L));
        assertEquals(List.of("TENANT_ADMIN"), users.selectRoleCodesByUserId(12L));
        verify(cache).evictUser(1L, "member");
        verify(cache).evictUserMenu(12L);
        service.assignUserRoles(12L, List.of());
        assertTrue(users.selectRoleCodesByUserId(12L).isEmpty());
        TenantContextHolder.setTenantId(2L);
        assertEquals(List.of("TENANT_ADMIN"), users.selectRoleCodesByUserId(22L));
    }

    @Test
    void tenantAdministratorManagesMembersButCannotManagePlatformOrChangeTenant() {
        var role = new UserContext.DataScopeRoleInfo();
        role.setRoleCode("TENANT_ADMIN");
        actor.setRoles(List.of(role));
        access.checkGrants(List.of(3L, 5L));
        access.checkUsers(List.of(account(11, 1, 0)));
        denied(() -> access.checkGrants(List.of(1L)));
        denied(() -> AdminAccess.checkDefinition("TENANT_ADMIN"));
        denied(() -> access.accountType(0, 1));
        denied(() -> access.accountType(0, 2));
        denied(() -> access.checkUsers(List.of(account(9, 1, 2))));
        var controller = new SysTenantController(null, tenants);
        assertEquals(true, controller.publicEnabled().getData().get("enabled"));
        denied(() -> controller.getInfo(1L));
        TenantContextHolder.setTenantId(2L);
        denied(access::tenant);
    }

    @Test
    void platformAccountNeedsASelectedTenantForUserAdministration() {
        actor.setAccountType(2);
        TenantContextHolder.setTenantId(2L);
        assertEquals(2L, access.tenant());
        access.checkUsers(List.of(account(22, 2, 0)));
        denied(() -> access.checkUsers(List.of(account(11, 1, 0))));
        access.checkGrants(List.of(1L));
        assertEquals(2, access.accountType(0, 2));
        assertEquals(1, access.accountType(1, null));
        assertEquals(400, assertThrows(BusinessException.class, () -> access.accountType(0, 1)).getCode());
        TenantContextHolder.setIgnore(true);
        denied(access::tenant);
        TenantContextHolder.clear();
        denied(access::tenant);
    }
}
