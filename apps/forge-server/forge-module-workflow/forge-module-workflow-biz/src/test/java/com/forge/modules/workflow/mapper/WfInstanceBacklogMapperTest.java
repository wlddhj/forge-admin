package com.forge.modules.workflow.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.workflow.framework.instance.WorkflowBacklogRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WfInstanceBacklogMapperTest {

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    void countsOnlyActiveRowsInWindowAndTenantAndMergesVersions() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(data);
        jdbc.execute("CREATE TABLE flw_process (id BIGINT, tenant_id VARCHAR(50), process_key VARCHAR(100), process_name VARCHAR(100))");
        jdbc.execute("CREATE TABLE flw_instance (id BIGINT, tenant_id VARCHAR(50), process_id BIGINT, create_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE flw_his_instance (id BIGINT, tenant_id VARCHAR(50), process_id BIGINT, create_time TIMESTAMP)");
        jdbc.update("INSERT INTO flw_process VALUES (1, '7', 'buy', '采购 v1'), (2, '7', 'buy', '采购 v2'),"
                + " (3, '7', 'travel', '出差'), (4, '8', 'buy', '另一个租户的采购'), (5, '7', 'expense', '报销')");
        var through = LocalDateTime.of(2026, 12, 9, 10, 0);
        var from = through.minusDays(7);
        jdbc.update("INSERT INTO flw_instance VALUES (11, '7', 1, ?), (12, '7', 2, ?), (13, '7', 3, ?),"
                        + " (14, '7', 2, ?), (15, '8', 4, ?), (16, '7', 5, ?), (17, '7', 5, ?)",
                from, through, through, from.minusSeconds(1), through, through, through.plusSeconds(1));
        jdbc.update("INSERT INTO flw_his_instance VALUES (21, '7', 3, ?)", through);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        var plugins = new MybatisPlusInterceptor();
        plugins.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(new TenantProperties())));
        factory.setPlugins(plugins);
        factory.setMapperLocations(new ClassPathResource("mapper/workflow/WfInstanceQueryMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(WfInstanceQueryMapper.class);

        TenantContextHolder.setTenantId(7L);
        assertEquals(List.of(new WorkflowBacklogRow("buy", "采购 v2", 2),
                        new WorkflowBacklogRow("expense", "报销", 1), new WorkflowBacklogRow("travel", "出差", 1)),
                mapper.selectActiveBacklog(from, through, 10));
        assertEquals(List.of(new WorkflowBacklogRow("buy", "采购 v2", 2)), mapper.selectActiveBacklog(from, through, 1));
        TenantContextHolder.setTenantId(8L);
        assertEquals(List.of(new WorkflowBacklogRow("buy", "另一个租户的采购", 1)), mapper.selectActiveBacklog(from, through, 10));
    }
}
