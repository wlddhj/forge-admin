package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.enumeration.DataScope;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.common.utils.DeptDataScopeUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.system.dto.dept.DeptImportResult;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.mapper.SysDeptMapper;
import com.forge.modules.system.mapper.SysTenantMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import com.forge.modules.system.service.SysDeptService;
import com.forge.modules.system.service.dept.DeptImportBatch;
import com.forge.modules.system.service.dept.DeptImportBatch.Row;
import com.forge.modules.system.service.impl.SysDeptServiceImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用真实事务边界验证部门导入在失败、并发和租户切换场景下的写入行为。 */
@SpringJUnitConfig(DeptImportTransactionTest.TestConfig.class)
class DeptImportTransactionTest {

    @Autowired
    private SysDeptService service;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM sys_dept");
        jdbc.update("DELETE FROM sys_user");
        jdbc.update("DELETE FROM sys_tenant");
        jdbc.update("INSERT INTO sys_tenant (id, code) VALUES (1, 'default'), (2, 'other')");
        setContext(1L, 1L, 0, DataScope.ALL);
    }

    @AfterEach
    void clearContext() {
        UserContext.clear();
        TenantContextHolder.clear();
        DeptDataScopeUtils.clearCache();
    }

    @Test
    void validatesWithoutWritesThenBuildsParentsAndRefreshesCacheAfterCommit() {
        jdbc.update("INSERT INTO sys_dept (tenant_id, dept_name, parent_id, ancestors) VALUES (1, '总部', 0, '0')");
        long root = idOf("总部");
        DeptImportBatch batch = batch(row(2, "客服组", "总部", "华东区"), row(4, "华东区", "总部"));

        DeptImportResult preview = service.validateDeptImport(batch);
        assertEquals(2, preview.validRows());
        assertEquals(0, preview.createdCount());
        assertEquals(1, countDepts());

        assertEquals(2, service.importDepts(batch, preview.tenantId()).createdCount());
        long region = idOf("华东区");
        assertEquals(region, jdbc.queryForObject("SELECT parent_id FROM sys_dept WHERE dept_name = '客服组'", Long.class));
        assertEquals("0," + root + "," + region,
                jdbc.queryForObject("SELECT ancestors FROM sys_dept WHERE dept_name = '客服组'", String.class));
        assertTrue(DeptDataScopeUtils.getChildDeptIds(root).contains(idOf("客服组")));
    }

    @Test
    void rejectsInvalidBatchAndRollsBackAnInsertFailure() {
        DeptImportResult invalid = service.importDepts(batch(row(2, "合法部门"), row(4, "孤立部门", "不存在")), 1L);
        assertEquals(0, invalid.createdCount());
        assertEquals(4, invalid.errors().getFirst().rowNumber());
        assertEquals(0, countDepts());

        assertThrows(DataAccessException.class, () ->
                service.importDepts(batch(row(2, "测试部门"), row(4, "拒绝写入", "测试部门")), 1L));
        assertEquals(0, countDepts());
    }

    @Test
    void isolatesSwitchedTenantAndRejectsUnauthorizedContext() {
        jdbc.update("INSERT INTO sys_dept (tenant_id, dept_name, parent_id, ancestors) VALUES (1, '总部', 0, '0')");
        DeptImportBatch child = batch(row(2, "客服组", "总部"));

        setContext(2L, 1L, 0, DataScope.ALL);
        assertEquals(ResultCode.FORBIDDEN.getCode(),
                assertThrows(BusinessException.class, () -> service.validateDeptImport(child)).getCode());
        setContext(1L, 1L, 0, DataScope.DEPT);
        assertEquals(ResultCode.FORBIDDEN.getCode(),
                assertThrows(BusinessException.class, () -> service.validateDeptImport(child)).getCode());

        setContext(2L, 1L, 2, DataScope.SELF);
        assertEquals(0, service.validateDeptImport(child).validRows());
        assertThrows(BusinessException.class, () -> service.importDepts(batch(row(2, "总部")), 1L));
        assertEquals(1, service.importDepts(batch(row(2, "总部")), 2L).createdCount());
        assertEquals(1, service.importDepts(child, 2L).createdCount());
        assertEquals(2L, jdbc.queryForObject("SELECT tenant_id FROM sys_dept WHERE dept_name = '客服组'", Long.class));
    }

    @Test
    void importsByExactEnabledAccountInOperationTenant() {
        jdbc.update("""
                INSERT INTO sys_user (id, tenant_id, username, nickname, status)
                VALUES (11, 1, 'leader', '同名用户', 1), (22, 2, 'leader', '同名用户', 1),
                       (23, 2, 'disabled', '停用用户', 0), (14, 1, 'another', '其他租户用户', 1)
                """);
        setContext(2L, 1L, 2, DataScope.ALL);
        assertEquals(List.of(22L), service.listLeaderOptions().stream().map(option -> option.id()).toList());
        Row valid = row(2, "客服组");
        valid.request().setLeader("leader");
        Row disabled = row(3, "业务组");
        disabled.request().setLeader("disabled");
        Row otherTenant = row(5, "后勤组");
        otherTenant.request().setLeader("another");

        DeptImportResult rejected = service.importDepts(batch(valid, disabled, otherTenant), 2L);
        assertEquals(List.of(3, 5), rejected.errors().stream().map(DeptImportResult.RowError::rowNumber).toList());
        assertEquals(0, countDepts());
        assertEquals(1, service.importDepts(batch(valid), 2L).createdCount());
        assertEquals(22L, jdbc.queryForObject("SELECT leader_user_id FROM sys_dept WHERE dept_name = '客服组'", Long.class));
    }

    @Test
    void editPreservesOmittedLeaderAndClearsExplicitNull() {
        jdbc.update("INSERT INTO sys_user (id, tenant_id, username, status) VALUES (11, 1, 'leader', 1), (22, 2, 'other', 1)");
        DeptRequest request = row(2, "客服组").request();
        request.setLeaderUserId(22L);
        assertThrows(BusinessException.class, () -> service.addDept(request));
        request.setLeaderUserId(11L);
        service.addDept(request);

        long id = idOf("客服组");
        ObjectMapper json = new ObjectMapper();
        service.updateDept(json.readValue("{\"id\":" + id + ",\"deptName\":\"客服组\"}", DeptRequest.class));
        assertEquals(11L, service.getDeptDetail(id).getLeaderUserId());

        service.updateDept(json.readValue("{\"id\":" + id + ",\"deptName\":\"客服组\",\"leaderUserId\":null}", DeptRequest.class));
        assertNull(service.getDeptDetail(id).getLeaderUserId());
        assertNull(service.getDeptDetail(id).getLeader());
    }

    @Test
    void concurrentImportsCanCreateAPathOnlyOnce() throws Exception {
        DeptImportBatch batch = batch(row(2, "并发导入"));
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> concurrentImport(batch, start));
            var second = executor.submit(() -> concurrentImport(batch, start));
            start.countDown();
            DeptImportResult left = first.get(10, TimeUnit.SECONDS);
            DeptImportResult right = second.get(10, TimeUnit.SECONDS);
            assertEquals(1, left.createdCount() + right.createdCount());
            assertEquals(1, left.errors().size() + right.errors().size());
        }
        assertEquals(1, countDepts());
    }

    private DeptImportResult concurrentImport(DeptImportBatch batch, CountDownLatch start) throws InterruptedException {
        setContext(1L, 1L, 0, DataScope.ALL);
        try {
            assertTrue(start.await(5, TimeUnit.SECONDS));
            return service.importDepts(batch, 1L);
        } finally {
            UserContext.clear();
            TenantContextHolder.clear();
        }
    }

    private int countDepts() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sys_dept", Integer.class);
    }

    private long idOf(String name) {
        return jdbc.queryForObject("SELECT id FROM sys_dept WHERE dept_name = ?", Long.class, name);
    }

    private static DeptImportBatch batch(Row... rows) {
        return new DeptImportBatch(List.of(rows), List.of());
    }

    private static Row row(int number, String name, String... parent) {
        DeptRequest request = new DeptRequest();
        request.setDeptName(name);
        request.setSortOrder(0);
        request.setStatus(1);
        return new Row(number, List.of(parent), request);
    }

    private static void setContext(Long tenant, Long userTenant, int accountType, DataScope scope) {
        TenantContextHolder.setTenantId(tenant);
        UserContext user = new UserContext();
        user.setTenantId(userTenant);
        user.setAccountType(accountType);
        user.setMaxDataScope(scope);
        UserContext.set(user);
    }

    /** 使用 H2 临时库，或通过 forge.test.dept-import.mysql-port 指定本机测试实例中的空库 dept_import_tx。 */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TestConfig {

        @Bean
        DataSource deptDataSource() {
            String mysqlPort = System.getProperty("forge.test.dept-import.mysql-port");
            String url = mysqlPort == null ? "jdbc:h2:mem:dept_import_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"
                    : "jdbc:mysql://127.0.0.1:" + Integer.parseInt(mysqlPort) + "/dept_import_tx?allowPublicKeyRetrieval=true";
            DriverManagerDataSource dataSource = new DriverManagerDataSource(url, mysqlPort == null ? "sa" : "root", "");
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            // 仅在空库建表。已有同名表时初始化失败，避免在其他库运行测试数据清理。
            jdbc.execute("""
                    CREATE TABLE sys_tenant (
                        id BIGINT PRIMARY KEY, code VARCHAR(32), status INT DEFAULT 1,
                        deleted INT DEFAULT 0, expire_time TIMESTAMP NULL
                    )
                    """);
            jdbc.execute("""
                    CREATE TABLE sys_user (
                        id BIGINT PRIMARY KEY, tenant_id BIGINT NOT NULL,
                        username VARCHAR(50), nickname VARCHAR(50), status INT DEFAULT 1, deleted INT DEFAULT 0
                    )
                    """);
            jdbc.execute("""
                    CREATE TABLE sys_dept (
                        id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL,
                        dept_name VARCHAR(50) NOT NULL CHECK (dept_name <> '拒绝写入'),
                        parent_id BIGINT NOT NULL, ancestors VARCHAR(500),
                        leader VARCHAR(50), leader_user_id BIGINT, email VARCHAR(100), phone VARCHAR(20),
                        status INT DEFAULT 1, sort_order INT DEFAULT 0,
                        create_time TIMESTAMP, update_time TIMESTAMP, deleted INT DEFAULT 0
                    )
                    """);
            return dataSource;
        }

        @Bean
        SqlSessionFactory deptSessionFactory(DataSource dataSource) throws Exception {
            TenantProperties tenantProperties = new TenantProperties();
            tenantProperties.setIgnoreTables(Set.of("sys_tenant"));
            MybatisPlusInterceptor plugins = new MybatisPlusInterceptor();
            plugins.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenantProperties)));
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setConfiguration(new MybatisConfiguration());
            factory.setPlugins(plugins);
            factory.setMapperLocations(new ClassPathResource("mapper/system/SysDeptMapper.xml"),
                    new ClassPathResource("mapper/system/SysTenantMapper.xml"),
                    new ClassPathResource("mapper/system/SysUserMapper.xml"));
            return factory.getObject();
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        SqlSessionTemplate sqlSessionTemplate(SqlSessionFactory factory) {
            return new SqlSessionTemplate(factory);
        }

        @Bean
        SysDeptMapper sysDeptMapper(SqlSessionTemplate template) {
            return template.getMapper(SysDeptMapper.class);
        }

        @Bean
        SysDeptService sysDeptService(SysDeptMapper mapper, SqlSessionTemplate template) {
            return new SysDeptServiceImpl(mapper, template.getMapper(SysTenantMapper.class),
                    template.getMapper(SysUserMapper.class), new TenantProperties());
        }
    }
}
