package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.task.TaskCenterService;
import com.forge.modules.ai.controller.admin.TaskCenterController;
import com.forge.modules.ai.dto.agent.TaskCenter.*;
import com.forge.modules.ai.mapper.TaskCenterMapper;
import com.forge.modules.contract.framework.ai.ContractReviewSource;
import com.forge.modules.contract.framework.ai.ContractReviewTaskDefinition;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.mapper.CtTemplateMapper;
import com.forge.modules.contract.framework.ai.ContractDraftTaskDefinition;
import com.forge.modules.contract.service.impl.ContractTemplateServiceImpl;
import com.forge.modules.workflow.framework.ai.WorkflowBatchDiagnosisTask;
import org.apache.ibatis.session.SqlSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 真实租户拦截器、业务范围检查、审批候选与数据库分页。测试仅写独立的合成数据。 */
class TaskCenterIntegrationTest {
    private static final String ACCESS = "ai:task-center:query";
    private static final String RUN = "ai:agent:query";
    private static final String BOT = "ai:bot:query";
    private static final String[] ALL = {ACCESS, RUN, BOT, "contract:contract:list", "contract:contract:review"};
    private JdbcTemplate db;
    private TaskCenterController api;

    @BeforeEach
    void setup() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("schedule-h2.sql"), new ClassPathResource("bot-pilot-h2.sql")).execute(source);
        db = new JdbcTemplate(source);
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_agent_config"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentJobExecutionMapper.xml"),
                new ClassPathResource("mapper/ai/TaskCenterMapper.xml"));
        SqlSession session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(CtContractMapper.class);
        session.getConfiguration().addMapper(CtTemplateMapper.class);
        var templates = new ContractTemplateServiceImpl(session.getMapper(CtTemplateMapper.class),
                null, null, null, null, null, null);
        var draft = new ContractDraftTaskDefinition(null, templates);
        var workflow = new WorkflowBatchDiagnosisTask(null, null, tenants);
        var contracts = new ContractReviewSource(session.getMapper(CtContractMapper.class), null, null, null, tenants);
        var definition = new ContractReviewTaskDefinition(contracts, null, null);
        var service = new TaskCenterService(new JobAccess(null, null, tenants, null, null),
                session.getMapper(TaskCenterMapper.class), List.of(definition, draft, workflow));
        var controller = new ProxyFactory(new TaskCenterController(service));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (TaskCenterController) controller.getProxy();
        login(7, 71, ALL);
    }

    private void login(long tenant, long user, String... codes) {
        TenantContextHolder.setTenantId(tenant);
        var identity = new UserContext();
        identity.setTenantId(tenant);
        identity.setUserId(user);
        identity.setAccountType(0);
        UserContext.set(identity);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("test", null, codes));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        UserContext.clear();
        SecurityContextHolder.clearContext();
    }

    private Page page(View view) {
        var q = new Query();
        q.setView(view);
        return api.list(q).getData();
    }

    private void schedule() {
        db.update("INSERT INTO ai_agent_job(id,tenant_id,job_name,cron_expression) VALUES(11,7,'定时巡检','test')");
        db.update("""
                INSERT INTO ai_agent_job_execution(id,tenant_id,job_id,requester_id,window_time,attempt_no,trigger_type,state,deadline_time,run_id)
                VALUES(1,7,11,72,'2026-12-12',1,'MANUAL','FAILED',NOW(),101),
                      (2,7,11,71,'2026-12-12',2,'RETRY','WAITING_APPROVAL',NOW(),102)
                """);
        db.update("""
                INSERT INTO ai_bot(id,tenant_id,owner_id,template_code,bot_name,first_time,interval_hours,daily_limit)
                VALUES(11,7,71,'sample','我的岗位','09:00',24,1)
                """);
        db.update("""
                INSERT INTO ai_bot_execution(id,tenant_id,owner_id,bot_id,window_time,attempt_no,trigger_type,state,deadline_time,
                    revision,budget_day,budget_state,daily_limit,run_id,draft)
                VALUES(1,7,71,11,'2026-12-12',1,'SCHEDULE','SUCCEEDED',NOW(),1,'2026-12-12','USED',1,103,'私有草稿')
                """);
        // 固定跨表提交时间，确保同秒排序不依赖测试机执行速度。
        db.update("UPDATE ai_agent_job_execution SET create_time='2026-12-12 08:00:00' WHERE tenant_id=7");
        db.update("UPDATE ai_bot_execution SET create_time='2026-12-12 08:00:00' WHERE tenant_id=7");
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,trigger_type,status,final_answer)
                VALUES(101,7,0,'MANUAL','FAILED','敏感输出'),(102,7,0,'MANUAL','WAITING_APPROVAL',NULL),
                      (103,7,71,'BUSINESS','SUCCEEDED','真实结果')
                """);
    }

    @Test
    void separatesAttemptsAndSameNumbersAndFollowsApprovalToActualFinish() {
        schedule();
        assertEquals(new Counts(1,0,0,1,1,3), page(View.MINE).counts());
        var all = page(View.SCHEDULED);
        assertEquals(List.of("BOT:1","JOB:2","JOB:1"), all.records().stream().map(r -> r.source()+":"+r.recordId()).toList());
        var text = new ObjectMapper().writeValueAsString(all);
        assertFalse(text.contains("私有草稿") || text.contains("敏感输出") || text.contains("真实结果"));
        var retry = all.records().get(1);
        assertEquals(2, retry.attemptNo());
        assertEquals(all.records().getLast().windowTime(), retry.windowTime());
        assertNull(all.records().getLast().runId());
        assertEquals(102L, retry.runId());
        db.update("UPDATE ai_agent_run SET status='RUNNING' WHERE id=102");
        assertEquals(102L, page(View.RUNNING).records().getFirst().runId());
        db.update("UPDATE ai_agent_run SET status='SUCCEEDED',end_time=NOW() WHERE id=102");
        assertEquals(2, page(View.COMPLETED).total());
        assertNotNull(page(View.SCHEDULED).records().get(1).finishedAt());
        login(7, 72, ALL);
        assertEquals(0, page(View.MINE).total());
        assertEquals(2, page(View.SCHEDULED).total());
        assertNull(page(View.SCHEDULED).records().getFirst().runId());
        login(8, 71, ALL);
        assertEquals(0, page(View.SCHEDULED).total());
    }

    @Test
    void deduplicatesBothLegacyAndMultiStepRunsBeforeCountingAndRechecksObjects() {
        db.update("INSERT INTO ct_contract(id,tenant_id,title,template_id,template_version_id) VALUES(5,7,'合同',1,1)");
        db.update("""
                INSERT INTO ai_agent_task(id,tenant_id,user_id,task_type,scope_key,subject_key,title,status,total_count,input_json,run_id)
                VALUES (1,7,71,'contract-review','contract:5','v1','评审','SUCCEEDED',2,'{}',NULL),
                       (2,7,71,'contract-review','contract:5','v2','评审','FAILED',2,'{}',3),
                       (3,7,71,'contract-review','contract:6','v3','失效合同','QUEUED',2,'{}',NULL),
                       (4,7,72,'contract-review','contract:5','v4','他人合同','FAILED',2,'{}',NULL)
                """);
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,trigger_type,status,parent_task_id) VALUES
                (1,7,71,'BUSINESS','SUCCEEDED',1),(2,7,71,'BUSINESS','SUCCEEDED',1),(3,7,71,'BUSINESS','FAILED',NULL)
                """);
        assertEquals(new Counts(2,0,0,1,1,0), page(View.MINE).counts());
        assertEquals(2L, page(View.COMPLETED).records().getFirst().runId());
        assertEquals(3L, page(View.FAILED).records().getFirst().runId());
        login(7, 71, ACCESS, RUN);
        assertEquals(0, page(View.MINE).total());
        login(7, 71, ACCESS, "contract:contract:list", "contract:contract:review");
        assertNull(page(View.FAILED).records().getFirst().runId());
        db.update("UPDATE ct_contract SET deleted=id WHERE id=5");
        assertEquals(0, page(View.MINE).total());
    }

    @Test
    void pendingCountsOnlyActionableTodosAndNeverGrantsRunAccess() {
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,status,last_node) VALUES
                (1,7,72,'WAITING_APPROVAL',NULL),(2,7,72,'SUCCEEDED',NULL),(3,7,72,'WAITING_APPROVAL','bot.report')
                """);
        db.update("""
                INSERT INTO ai_agent_todo(id,tenant_id,run_id,status,title,approver_ids) VALUES
                (1,7,1,'PENDING','候选','[71]'),(2,7,1,'PENDING','其他人','[72]'),(3,7,1,'PENDING','通用',NULL),
                (4,7,1,'APPROVED','已办理','[71]'),(5,7,2,'PENDING','无效','[71]'),(6,7,3,'PENDING','汇报','[71]')
                """);
        login(7, 71, ACCESS);
        var todo = page(View.PENDING);
        assertEquals(new Counts(0,1,0,0,0,0), todo.counts());
        assertEquals("候选", todo.records().getFirst().title());
        assertNull(todo.records().getFirst().runId());
        login(7, 71, ACCESS, "ai:agent:reject", BOT, "ai:bot:approve");
        assertEquals(3, page(View.PENDING).total());
        db.update("UPDATE ai_agent_todo SET status='APPROVED' WHERE id=1");
        assertEquals(2, page(View.PENDING).total());
        login(8, 71, ACCESS, "ai:agent:approve");
        assertEquals(0, page(View.PENDING).total());
    }

    @Test
    void filtersBeforeStablePaginationIncludingTheEndDate() {
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,status,team_id,start_time) VALUES
                (10,7,71,'FAILED',NULL,'2026-12-11 23:59:59'),(11,7,71,'FAILED',NULL,'2026-12-11 23:59:59'),
                (12,7,71,'FAILED',1,'2026-12-11 23:59:59'),(13,7,71,'INVALID_OUTPUT',NULL,'2026-12-12'),
                (14,7,72,'RUNNING',NULL,'2026-12-11'),(15,8,71,'FAILED',NULL,'2026-12-11')
                """);
        assertEquals(4, page(View.FAILED).total());
        var q = new Query();
        q.setStartDate(LocalDate.of(2026,12,11));
        q.setEndDate(q.getStartDate());
        q.setState(State.FAILED);
        q.setPageSize(1);
        assertEquals(new Counts(3,0,0,3,0,0), api.list(q).getData().counts());
        assertEquals(11, api.list(q).getData().records().getFirst().recordId());
        q.setPageNum(2);
        assertEquals(10, api.list(q).getData().records().getFirst().recordId());
        q.setSource(Source.TEAM);
        assertTrue(api.list(q).getData().records().isEmpty());
        assertEquals(1, api.list(q).getData().total());
        q.setStartDate(q.getEndDate().plusDays(1));
        assertThrows(BusinessException.class, () -> api.list(q));
    }

    @Test
    void intersectsTemplateScopesAndWorkflowRoleBeforeSumming() {
        db.update("INSERT INTO ct_template(id,tenant_id,name,category_id) VALUES(9,7,'模板',1),(10,8,'跨租户',1)");
        db.update("""
                INSERT INTO ai_agent_task(id,tenant_id,user_id,task_type,scope_key,subject_key,title,status,total_count,input_json)
                VALUES (1,7,71,'contract-template-long-draft','new','1','新建','SUCCEEDED',6,'{}'),
                       (2,7,71,'contract-template-long-draft','template:9','1','修改','RUNNING',6,'{}'),
                       (3,7,71,'contract-template-long-draft','template:10','1','其他模板','SUCCEEDED',6,'{}'),
                       (4,7,71,'workflow-batch-diagnosis','instances','a','诊断','FAILED',1,'{}'),
                       (5,7,71,'contract-template-long-draft','template:9999999999999999999','1','无效','FAILED',1,'{}')
                """);
        login(7,71,ACCESS,"contract:template:version","workflow:instance:query","workflow:callback:query");
        assertEquals(new Counts(1,0,1,0,0,0), page(View.MINE).counts());
        login(7,71,ACCESS,"contract:template:version","contract:template:create","workflow:instance:query","workflow:callback:query");
        UserContext.get().setAccountType(1);
        assertEquals(new Counts(3,0,1,1,1,0), page(View.MINE).counts());
        db.update("UPDATE ct_template SET deleted=id WHERE id=9");
        assertEquals(2, page(View.MINE).total());
    }

    @Test
    void requiresOriginalSchedulePrivilegesAndValidRunLink() {
        schedule();
        login(7,71,ACCESS);
        assertEquals(0, page(View.SCHEDULED).total());
        login(7,71,ACCESS,BOT);
        var bot = page(View.SCHEDULED);
        assertEquals(1, bot.total());
        assertNull(bot.records().getFirst().runId());
        login(7,71,ACCESS,RUN);
        assertEquals(0, page(View.MINE).total());
        assertEquals(2, page(View.SCHEDULED).total());
        db.update("UPDATE ai_agent_run SET status='INVALID_OUTPUT' WHERE id=102");
        assertEquals(2, page(View.FAILED).total());
        assertEquals("FAILED", page(View.SCHEDULED).records().getFirst().state());
        db.update("UPDATE ai_agent_run SET trigger_type='CONVERSATION' WHERE id=102");
        var invalid = page(View.SCHEDULED).records().getFirst();
        assertNull(invalid.runId());
        assertEquals("WAITING_APPROVAL", invalid.state());
        db.update("UPDATE ai_agent_job SET deleted=1 WHERE id=11");
        assertEquals(0, page(View.SCHEDULED).total());
    }

    @Test
    void requiresEntryPermissionAndConcreteTenant() {
        login(7,71,RUN);
        assertThrows(AccessDeniedException.class, () -> page(View.MINE));
        login(7,71,ALL);
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> page(View.MINE));
    }
}
