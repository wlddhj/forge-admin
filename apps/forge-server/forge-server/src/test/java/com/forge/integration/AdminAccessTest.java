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
import com.forge.framework.plugin.menu.PluginMenuFilter;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.system.controller.admin.SysTenantController;
import com.forge.modules.system.dto.log.OperationLogQueryRequest;
import com.forge.modules.system.dto.user.UserImportDTO;
import com.forge.modules.system.dto.user.UserRequest;
import com.forge.modules.system.dto.user.UserRoleAssignRequest;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysConfigMapper;
import com.forge.modules.system.mapper.SysDeptMapper;
import com.forge.modules.system.mapper.SysDictTypeMapper;
import com.forge.modules.system.mapper.SysMenuMapper;
import com.forge.modules.system.mapper.SysOperationLogMapper;
import com.forge.modules.system.mapper.SysPositionMapper;
import com.forge.modules.system.mapper.SysRoleMapper;
import com.forge.modules.system.mapper.SysRoleMenuMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.mapper.SysUserPositionMapper;
import com.forge.modules.system.mapper.SysUserRoleMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.DashboardService;
import com.forge.modules.system.service.PermissionAudit;
import com.forge.modules.system.service.PermissionMenuPolicy;
import com.forge.modules.system.service.SysMenuService;
import com.forge.modules.system.service.UserAuthCacheService;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.impl.DashboardServiceImpl;
import com.forge.modules.system.service.impl.PermissionDiagnosisServiceImpl;
import com.forge.modules.system.service.impl.SysOperationLogServiceImpl;
import com.forge.modules.system.service.impl.SysRoleServiceImpl;
import com.forge.modules.system.service.impl.SysUserServiceImpl;
import com.forge.modules.system.service.impl.UserAuthCacheServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** 在独立 H2 库运行真实角色、权限 SQL 和租户拦截器，验证管理授权的两个写入方向。 */
class AdminAccessTest {

    private final TenantProperties tenants = new TenantProperties();
    private final UserContext actor = new UserContext();
    private JdbcTemplate jdbc;
    private AdminAccess access;
    private PermissionAudit audit;
    private SysOperationLogMapper logs;
    private TransactionTemplate transactions;
    private PermissionMenuPolicy menuPolicy;
    private SysRoleMapper roles;
    private SysUserMapper users;
    private SysPositionMapper positions;
    private SysUserPositionMapper links;
    private SysRoleMenuMapper roleMenus;
    private SysUserRoleMapper assignments;

    @BeforeEach
    void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(ds));
        // 角色及其菜单全局共享，只有成员绑定随操作租户切换。
        jdbc.execute("""
                CREATE TABLE sys_role (id BIGINT PRIMARY KEY, role_code VARCHAR(50), role_name VARCHAR(50),
                    description VARCHAR(255), is_fixed TINYINT, status TINYINT, sort_order INT, data_scope VARCHAR(64),
                    create_time TIMESTAMP, update_time TIMESTAMP, deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_user_role (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT, user_id BIGINT, role_id BIGINT);
                CREATE TABLE sys_role_menu (id BIGINT AUTO_INCREMENT PRIMARY KEY, role_id BIGINT, menu_id BIGINT);
                CREATE TABLE sys_menu (id BIGINT PRIMARY KEY, permission VARCHAR(100), status TINYINT, deleted TINYINT,
                    menu_name VARCHAR(50));
                CREATE TABLE sys_operation_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT,
                    title VARCHAR(100), business_type VARCHAR(50), operator_id BIGINT, operator_name VARCHAR(50),
                    request_method VARCHAR(10), request_url VARCHAR(500), dept_name VARCHAR(100), operate_ip VARCHAR(50),
                    operate_location VARCHAR(100), cost_time BIGINT, error_msg TEXT,
                    request_param TEXT, json_result TEXT, status TINYINT, operate_time TIMESTAMP);
                INSERT INTO sys_role(id,role_code,status,data_scope) VALUES
                    (1,'SUPER_ADMIN',1,'1'),(3,'TENANT_ADMIN',1,'1'),(5,'EMPLOYEE',1,'5');
                INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES (1,11,3),(1,12,5),(2,22,3);
                INSERT INTO sys_role_menu(role_id, menu_id) VALUES (3,6),(3,7);
                INSERT INTO sys_menu VALUES (6,'ai:agent:query',1,0,'查询'),(7,'hidden',0,0,'已停用');
                """);
        jdbc.execute("""
                CREATE TABLE sys_dept (id BIGINT PRIMARY KEY, tenant_id BIGINT, deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_user (id BIGINT PRIMARY KEY, tenant_id BIGINT, dept_id BIGINT, username VARCHAR(50),
                    nickname VARCHAR(50), phone VARCHAR(50), email VARCHAR(50), avatar VARCHAR(50), position_id BIGINT,
                    password VARCHAR(100), password_update_time TIMESTAMP, first_login TINYINT, phone_suffix VARCHAR(16),
                    account_type TINYINT, status TINYINT, last_login_time TIMESTAMP, last_login_ip VARCHAR(50),
                    password_error_count INT, lock_time TIMESTAMP, create_time TIMESTAMP, update_time TIMESTAMP,
                    deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_position (id BIGINT PRIMARY KEY, tenant_id BIGINT, dept_id BIGINT, position_name VARCHAR(50),
                    position_code VARCHAR(50), sort_order INT, status TINYINT, create_time TIMESTAMP, update_time TIMESTAMP,
                    deleted TINYINT DEFAULT 0);
                CREATE TABLE sys_user_position (tenant_id BIGINT, user_id BIGINT, position_id BIGINT);
                INSERT INTO sys_dept(id, tenant_id) VALUES (5,1),(6,1),(7,1),(8,2);
                INSERT INTO sys_user(id,tenant_id,dept_id) VALUES (11,1,5),(12,1,5),(13,1,6),(14,1,7),(22,2,8);
                INSERT INTO sys_position(id,tenant_id,dept_id) VALUES (12,1,6),(91,1,5),(92,2,8);
                INSERT INTO sys_user_position VALUES (1,12,91),(2,12,12);
                """);
        jdbc.update("UPDATE sys_user SET username='member',status=1,account_type=0");
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("sys_role", "sys_menu", "sys_role_menu"));
        var rules = new DataPermissionRuleFactoryImpl(List.of(new DeptDataPermissionRule(tenants)));
        var plugin = new MybatisPlusConfig(new DataPermissionRuleHandler(rules)).mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var config = new MybatisConfiguration();
        config.addMapper(SysOperationLogMapper.class);
        config.addMapper(SysDeptMapper.class);
        factory.setConfiguration(config);
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/system/SysUserMapper.xml"),
                new ClassPathResource("mapper/system/SysRoleMapper.xml"),
                new ClassPathResource("mapper/system/SysPositionMapper.xml"),
                new ClassPathResource("mapper/system/SysUserPositionMapper.xml"),
                new ClassPathResource("mapper/system/SysRoleMenuMapper.xml"),
                new ClassPathResource("mapper/system/SysUserRoleMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        users = withPermissions(session.getMapper(SysUserMapper.class));
        positions = withPermissions(session.getMapper(SysPositionMapper.class));
        roles = session.getMapper(SysRoleMapper.class);
        assignments = withPermissions(session.getMapper(SysUserRoleMapper.class));
        links = withPermissions(session.getMapper(SysUserPositionMapper.class));
        roleMenus = session.getMapper(SysRoleMenuMapper.class);
        access = new AdminAccess(tenants, roles, assignments, users, session.getMapper(SysDeptMapper.class), positions);
        logs = session.getMapper(SysOperationLogMapper.class);
        audit = new PermissionAudit(logs, access);
        var menus = mock(SysMenuService.class);
        doReturn(Set.of(6L, 7L)).when(menus).getPackageAllowedMenuIds(1L);
        menuPolicy = new PermissionMenuPolicy(menus, Optional.empty());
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
        var page = users.selectUserPageWithPermission(new Page<>(1, 10), null, null, null, null, null, null, null);
        assertEquals(expected.length, page.getTotal());
        assertEquals(List.of(expected), page.getRecords().stream().map(SysUser::getId).sorted().toList());
        var exported = users.selectUserListWithPermission(null, null, null, null, null, null, null);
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

    /** 账号、权限码、成员关系和审计均走真实 SQL，不装配与授权无关的资料服务。 */
    private SysUserServiceImpl userService(UserAuthCacheService cache) {
        var service = new SysUserServiceImpl(users, assignments, links, null, null, null, null, null, null,
                null, null, menuPolicy, null, cache, access, audit);
        ReflectionTestUtils.setField(service, "baseMapper", users);
        return service;
    }

    private SysRoleServiceImpl roleService(UserAuthCacheService cache) {
        var service = new SysRoleServiceImpl(roles, roleMenus, assignments, null, audit, null, cache, access);
        ReflectionTestUtils.setField(service, "baseMapper", roles);
        return service;
    }

    @Test
    void accountAndRoleAssignmentAreCheckedBeforeAnyBindingsAreReplaced() {
        var cache = mock(UserAuthCacheService.class);
        var service = userService(cache);
        var roleService = roleService(cache);
        actor.setMaxDataScope(DataScope.ALL);
        var member = account(12, 1, 0);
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
        actor.setMaxDataScope(DataScope.ALL);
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

    /** 认证组装走真实实现，模拟套餐、插件基础数据和缓存容器。 */
    private PermissionDiagnosisServiceImpl diagnosis() {
        var auth = new UserAuthCacheServiceImpl(new ConcurrentMapCacheManager(), users, null);
        ReflectionTestUtils.setField(auth, "sysRoleService", roleService(auth));
        ReflectionTestUtils.setField(auth, "sysUserService", userService(auth));
        return new PermissionDiagnosisServiceImpl(access, users, roles, auth, menuPolicy, audit);
    }

    @Test
    void diagnosisUsesTargetIdentityAndExplainsEachSourceWithoutChangingOperator() {
        actor.setMaxDataScope(DataScope.ALL);
        denied(() -> diagnosis().diagnose(11L));
        actor.setAccountType(2);
        jdbc.update("INSERT INTO sys_menu VALUES (8,'outside',1,0,'套餐外'),(9,'plugin',1,0,'插件')");
        jdbc.update("INSERT INTO sys_role_menu(role_id, menu_id) VALUES (3,8),(3,9),(5,6)");
        jdbc.update("INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES (1,11,5)");
        jdbc.update("UPDATE sys_role SET status=0 WHERE id=5");
        var menus = mock(SysMenuService.class);
        doReturn(Set.of(6L, 7L, 9L)).when(menus).getPackageAllowedMenuIds(1L);
        var plugins = mock(PluginMenuFilter.class);
        doReturn(List.of(9L)).when(plugins).getExcludedPluginMenuIds(1L);
        menuPolicy = new PermissionMenuPolicy(menus, Optional.of(plugins));
        var diagnosis = diagnosis();
        var result = diagnosis.diagnose(11L);
        assertSame(actor, UserContext.get());
        assertFalse(result.platformAdmin());
        assertTrue(result.tenantAdmin());
        assertEquals("1", result.dataScope());
        assertEquals(2, result.roles().size());
        assertEquals(List.of("ai:agent:query"), result.permissions());
        assertEquals(1, result.sources().stream().filter(row -> row.reason() == null).count());
        assertEquals(List.of("角色已停用", "菜单已停用", "租户套餐未包含", "插件未启用"),
                result.sources().stream().filter(row -> row.reason() != null).map(row -> row.reason()).toList());
        assertEquals(404, assertThrows(BusinessException.class, () -> diagnosis.diagnose(22L)).getCode());
        jdbc.update("UPDATE sys_user SET status=0 WHERE id=11");
        var disabled = diagnosis.diagnose(11L);
        assertFalse(disabled.tenantAdmin());
        assertTrue(disabled.permissions().isEmpty());
        assertTrue(disabled.sources().stream().allMatch(row -> "账号已停用".equals(row.reason())));
        actor.setAccountType(1);
        jdbc.update("UPDATE sys_user SET account_type=2 WHERE id=11");
        denied(() -> diagnosis.diagnose(11L));
        actor.setMaxDataScope(DataScope.SELF);
        assertEquals(404, assertThrows(BusinessException.class, () -> diagnosis.diagnose(11L)).getCode());
        TenantContextHolder.setTenantId(2L);
        denied(() -> diagnosis.diagnose(22L));
    }

    @Test
    void legacyFilterConversionAndRollbackPreserveRolesAndOnlyAuditCommittedChanges() {
        actor.setMaxDataScope(DataScope.ALL);
        jdbc.update("UPDATE sys_user SET account_type=1 WHERE id IN (11,22)");
        var page = users.selectUserPageWithPermission(new Page<>(1, 10), null, null, null, null, null, null, true);
        assertEquals(1, page.getTotal());
        assertEquals(List.of(11L), users.selectUserListWithPermission(null, null, null, null, null, null, true)
                .stream().map(SysUser::getId).toList());
        var service = diagnosis();
        denied(() -> service.retireLegacy(11L, true));
        actor.setAccountType(2);
        assertEquals(409, assertThrows(BusinessException.class, () -> service.retireLegacy(11L, false)).getCode());
        transactions.executeWithoutResult(tx -> {
            service.retireLegacy(11L, true);
            tx.setRollbackOnly();
        });
        assertEquals(1, access.managedUser(11L, false).getAccountType());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log", Integer.class));
        transactions.executeWithoutResult(tx -> service.retireLegacy(11L, true));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.retireLegacy(11L, true)).getCode());
        assertEquals(0, access.managedUser(11L, false).getAccountType());
        assertEquals(List.of(3L), users.selectRoleIdsByUserId(11L));
        assertTrue(service.diagnose(11L).tenantAdmin());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log", Integer.class));
        String snapshot = jdbc.queryForObject("SELECT json_result FROM sys_operation_log", String.class);
        assertTrue(snapshot.contains("账户类型"));
        assertFalse(snapshot.contains("member"));
    }

    @Test
    void managedDetailsRoleEchoAndWritesFollowTheSameScope() {
        actor.setMaxDataScope(DataScope.SELF);
        var service = userService(mock(UserAuthCacheService.class));
        assertEquals(List.of(5L), service.getUserRoleIds(12L));
        assertEquals(404, assertThrows(BusinessException.class, () -> service.getUserDetail(11L)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.getUserRoleIds(22L)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.assignUserRoles(13L, List.of())).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> service.deleteUsers(List.of(12L, 13L))).getCode());
        assertEquals(1, positions.selectManagedPositions(List.of(91L, 12L), true).size());
        assertEquals(91L, positions.selectManagedPositions(List.of(91L, 12L), false).getFirst().getId());
        assertEquals(List.of(5L), users.selectRoleIdsByUserId(12L));
    }

    @Test
    void roleReplacementKeepsInvisibleUsersAndAuditsOnlyChanges() {
        jdbc.update("INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES (1,13,5),(2,22,5)");
        actor.setMaxDataScope(DataScope.SELF);
        var service = roleService(mock(UserAuthCacheService.class));
        assertEquals(List.of(12L), service.getUserIdsByRoleId(5L));
        assertThrows(BusinessException.class, () -> service.assignUsers(5L, List.of(13L)));
        transactions.executeWithoutResult(tx -> service.assignUsers(5L, List.of()));
        assertEquals(List.of(13L), assignments.selectUserIdsByRoleId(5L));
        transactions.executeWithoutResult(tx -> service.assignUsers(5L, List.of(12L)));
        transactions.executeWithoutResult(tx -> service.assignUsers(5L, List.of(12L)));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE tenant_id=1 AND operator_id=12 "
                + "AND business_type='GRANT' AND title='授权变更[用户#12] 角色'", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT request_param FROM sys_operation_log WHERE id=1", String.class)
                .contains("移除角色ID"));
        TenantContextHolder.setTenantId(2L);
        assertEquals(List.of(22L), assignments.selectUserIdsByRoleId(5L));
    }

    @Test
    void memberPickerUsesActualMenuGrantsWithoutLeavingDepartmentOrTenant() {
        actor.setMaxDataScope(DataScope.DEPT);
        actor.setDeptId(5L);
        jdbc.update("INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES (1,12,3),(1,13,3)");
        jdbc.update("INSERT INTO sys_menu VALUES (8,'outside',1,0,'套餐外'),(9,'plugin',1,0,'插件')");
        jdbc.update("INSERT INTO sys_role_menu(role_id,menu_id) VALUES (3,8),(3,9)");
        jdbc.update("UPDATE sys_user SET account_type=2 WHERE id=11");
        var menus = mock(SysMenuService.class);
        doReturn(Set.of(6L, 7L, 9L)).when(menus).getPackageAllowedMenuIds(1L);
        var plugins = mock(PluginMenuFilter.class);
        doReturn(List.of(9L)).when(plugins).getExcludedPluginMenuIds(1L);
        menuPolicy = new PermissionMenuPolicy(menus, Optional.of(plugins));
        SysUserService service = withPermissions(userService(mock(UserAuthCacheService.class)));
        var requested = Set.of("ai:agent:query", "outside", "plugin", "hidden");
        var found = service.visibleMemberPermissions(requested);
        assertEquals(2, found.size());
        for (var member : found) {
            assertTrue(Set.of(11L, 12L).contains(member.id()));
            var expected = member.id() == 11L ? Set.of("ai:agent:query", "outside") : Set.of("ai:agent:query");
            assertEquals(expected, member.permissions());
        }
        doReturn(Set.of()).when(menus).getPackageAllowedMenuIds(1L);
        assertEquals(1, service.visibleMemberPermissions(requested).size());
        jdbc.update("UPDATE sys_user SET status=0 WHERE id=11");
        assertTrue(service.visibleMemberPermissions(requested).isEmpty());
        jdbc.update("UPDATE sys_user SET status=1 WHERE id=11");
        jdbc.update("UPDATE sys_role SET status=0 WHERE id=3");
        assertTrue(service.visibleMemberPermissions(requested).isEmpty());
    }

    @Test
    void dashboardSelectionAndDepartmentBindingsFollowManagedScope() {
        actor.setMaxDataScope(DataScope.DEPT);
        actor.setDeptId(5L);
        DashboardService dashboard = withPermissions(new DashboardServiceImpl(users, roles, mock(SysMenuMapper.class),
                mock(SysDeptMapper.class), positions, mock(SysDictTypeMapper.class), mock(SysConfigMapper.class),
                mock(SysOperationLogMapper.class)));
        SysUserService service = withPermissions(userService(mock(UserAuthCacheService.class)));
        assertEquals(2L, dashboard.getStats().getUserCount());
        assertEquals(1L, dashboard.getStats().getPositionCount());
        assertEquals(2, service.getAllUsersSimple().size());
        jdbc.update("INSERT INTO sys_user_position VALUES (1,12,12)");
        assertEquals(List.of(91L), links.selectPositionIdsByUserId(12L));
        access.checkDepartments(List.of(5L));
        access.checkPositions(List.of(91L));
        assertThrows(BusinessException.class, () -> access.checkDepartments(List.of(6L)));
        assertThrows(BusinessException.class, () -> access.checkPositions(List.of(12L)));
        actor.setMaxDataScope(DataScope.ALL);
        assertThrows(BusinessException.class, () -> access.checkDepartments(List.of(8L)));
        assertThrows(BusinessException.class, () -> access.checkPositions(List.of(92L)));
        assertEquals(4L, dashboard.getStats().getUserCount());
        assertEquals(2L, dashboard.getStats().getPositionCount());
        assertEquals(0, DataPermissionContextHolder.size());
    }

    @Test
    void importReportsScopeErrorsButRollsBackAccountChangesWhenAuditFails() {
        actor.setMaxDataScope(DataScope.DEPT);
        actor.setDeptId(5L);
        var service = userService(mock(UserAuthCacheService.class));
        jdbc.update("UPDATE sys_user SET username='target' WHERE id=12");
        var row = new UserImportDTO();
        row.setUsername("target");
        row.setNickname("测试成员");
        row.setStatus(0);
        row.setDeptId(6L);
        var denied = service.importUsers(List.of(row), true);
        assertTrue(denied.getFailureUsernames().containsKey("target"));
        assertEquals(1, access.managedUser(12L, false).getStatus());
        row.setDeptId(5L);
        // 模拟日志表拒绝写入。即使用户更新 SQL 已执行，也不能留下没有审计的授权变更。
        jdbc.execute("ALTER TABLE sys_operation_log ADD CONSTRAINT forbid_grant CHECK (business_type <> 'GRANT')");
        assertThrows(DataIntegrityViolationException.class, () -> transactions.executeWithoutResult(tx ->
                service.importUsers(List.of(row), true)));
        assertEquals(1, access.managedUser(12L, false).getStatus());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log", Integer.class));
    }

    @Test
    void grantLogPayloadRequiresDetailPermissionAndRemainsInOperationTenant() {
        transactions.executeWithoutResult(tx -> audit.membership(12L, List.of(5L), List.of(3L)));
        var service = new SysOperationLogServiceImpl(logs);
        var filter = new OperationLogQueryRequest();
        filter.setTitle("授权变更[用户#12]");
        filter.setBusinessType("GRANT");
        var list = new SimpleGrantedAuthority("system:log:list");
        var query = new SimpleGrantedAuthority("system:log:query");
        var original = SecurityContextHolder.getContext();
        try {
            var security = SecurityContextHolder.createEmptyContext();
            SecurityContextHolder.setContext(security);
            security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("viewer", null, List.of(list)));
            var summary = service.pageLogs(filter).getRecords().getFirst();
            assertEquals("授权变更[用户#12] 角色", summary.getTitle());
            assertNull(summary.getRequestParam());
            assertNull(summary.getJsonResult());
            security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("auditor", null, List.of(list, query)));
            var detail = service.pageLogs(filter).getRecords().getFirst();
            assertTrue(detail.getRequestParam().contains("移除角色ID"));
            assertTrue(detail.getJsonResult().contains("新增角色ID"));
            TenantContextHolder.setTenantId(2L);
            assertEquals(0L, service.pageLogs(filter).getTotal());
        } finally {
            SecurityContextHolder.setContext(original);
        }
    }

    @Test
    void roleMenuAndStatusProduceActualDiffAndCredentialFreeInitialAdminAudit() {
        actor.setAccountType(2);
        actor.setMaxDataScope(DataScope.ALL);
        var cache = mock(UserAuthCacheService.class);
        var service = roleService(cache);
        transactions.executeWithoutResult(tx -> {
            service.assignMenus(3L, List.of(6L));
            service.assignMenus(3L, List.of(6L));
            service.updateStatus(3L, 0);
        });
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE tenant_id=1", Integer.class));
        assertTrue(jdbc.queryForObject("SELECT request_param FROM sys_operation_log WHERE title='授权变更[角色#3] 菜单'",
                String.class).contains("[7]"));
        assertTrue(users.selectPermissionCodesByUserId(11L, null, null).isEmpty());
        var admin = account(22L, 2L, 0);
        admin.setPassword("sensitive-value");
        TenantContextHolder.setIgnore(true);
        transactions.executeWithoutResult(tx -> audit.initialAdmin(admin, 3L));
        assertTrue(TenantContextHolder.isIgnore());
        assertEquals(1L, TenantContextHolder.getTenantId());
        var records = jdbc.queryForList("SELECT json_result FROM sys_operation_log WHERE tenant_id=2", String.class);
        assertEquals(2, records.size());
        assertTrue(records.stream().noneMatch(row -> row.contains("sensitive-value")));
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
        assertEquals(409, assertThrows(BusinessException.class, () -> access.accountType(1, 0)).getCode());
        assertEquals(409, assertThrows(BusinessException.class, () -> access.accountType(1, 2)).getCode());
        assertEquals(400, assertThrows(BusinessException.class, () -> access.accountType(0, 1)).getCode());
        TenantContextHolder.setIgnore(true);
        denied(access::tenant);
        TenantContextHolder.clear();
        denied(access::tenant);
    }
}
