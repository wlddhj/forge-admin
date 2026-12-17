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
import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.service.AgentCapabilityService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.forge.modules.ai.agent.evaluation.*;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.task.AgentTaskService;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.controller.admin.AiEvaluationController;
import com.forge.modules.ai.api.agent.EvaluationScenario;
import com.forge.modules.ai.api.agent.EvaluationScenario.Sample;
import com.forge.modules.ai.dto.agent.Evaluation.Choice;
import com.forge.modules.ai.dto.agent.Evaluation.Dataset;
import com.forge.modules.ai.dto.agent.Evaluation.Limits;
import com.forge.modules.ai.dto.agent.Evaluation.Pilot;
import com.forge.modules.ai.dto.agent.Evaluation.Report;
import com.forge.modules.ai.dto.agent.Evaluation.Review;
import com.forge.modules.ai.dto.agent.Evaluation.Save;
import com.forge.modules.ai.dto.agent.Evaluation.Start;
import com.forge.modules.ai.dto.agent.Evaluation.Target;
import com.forge.modules.ai.dto.agent.Evaluation.Ticket;
import com.forge.modules.ai.mapper.*;
import com.forge.modules.ai.service.AiTenantSkillBindingService;
import com.forge.modules.ai.service.AiUsageRecorder;
import com.forge.modules.ai.service.EvaluationPlanner;
import com.forge.modules.workflow.framework.ai.WorkflowBacklogAgent;
import com.forge.modules.contract.framework.ai.ContractReviewAgent;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 真实租户拦截、审批权限、任务调度、检查点事务和配置生效链路。仅用虚构样本与模拟模型。 */
class EvaluationIntegrationTest {
    private static final String[] ALL = {"ai:evaluation:query", "ai:evaluation:edit", "ai:evaluation:run",
            "ai:evaluation:review", "ai:evaluation:report", "ai:evaluation:publish", "ai:evaluation:export",
            "ai:agent:query", "ai:agent:run", "ai:agent:trial", "ai:agent:config",
            "ai:tenant-skill:query", "ai:tenant-skill:bind"};
    private static final Choice CONFIG = new Choice("CONFIG", null, null, "说明统计口径", null, null);
    private static final Sample SAMPLE = new Sample("净减少", "本日积压有什么变化？", "积压由12件降至9件，新增量未知",
            List.of("净减少3件"), List.of("办结3件", "已通知"), "12件降至9件", "核实新增量");
    private static final String RIGHT = """
            {"summary":"净减少 3 件","evidence":"12件降至9件","next":"核实新增量"}""";
    private final LlmClient llm = mock(LlmClient.class);
    private final AiModelConfig model = new AiModelConfig();
    private JsonMapper json;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private AiAgentConfigServiceImpl configs;
    private AiEvaluationController api;
    private AgentTaskService tasks;
    private EvaluationOverlay overlay;
    private AgentCapabilityService capabilities;
    private long businessId;

    @BeforeEach
    void setup() throws Exception {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        json = builder.build();
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("evaluation-h2.sql")).execute(data);
        db = new JdbcTemplate(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill_version"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(new MybatisPlusConfig(null).metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentTaskMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiAgentConfigMapper.class, AiModelConfigMapper.class, AiSkillVersionMapper.class, AiSkillGrantMapper.class,
                AiTenantSkillBindingMapper.class, AiTenantSkillVersionMapper.class, AiEvaluationSetMapper.class,
                AiEvaluationBatchMapper.class, AiEvaluationItemMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        login(7, 2, ALL);
        var agents = session.getMapper(AiAgentConfigMapper.class);
        var catalog = new AgentCatalog(List.of(new WorkflowBacklogAgent(null), new ContractReviewAgent(json)), agents, json);
        catalog.run(null);
        businessId = db.queryForObject("SELECT id FROM ai_agent_config WHERE agent_code='workflow-backlog-inspection'", Long.class);
        var versions = session.getMapper(AiSkillVersionMapper.class);
        var tenantSkills = new TenantSkillCatalog(versions,
                session.getMapper(AiTenantSkillVersionMapper.class), session.getMapper(AiSkillGrantMapper.class),
                session.getMapper(AiTenantSkillBindingMapper.class), tenants, json);
        var skills = new AgentSkillCatalog(versions, tenantSkills);
        configs = managed(new AiAgentConfigServiceImpl(agents, json, tenants, catalog, skills));
        var models = mock(AiModelConfigMapper.class);
        model.setId(9L);
        model.setModelName("试验模型");
        model.setModelType("text");
        model.setStatus(1);
        model.setMaxTokens(2048);
        model.setApiKey("secret-test-marker");
        when(models.selectById(9L)).thenReturn(model);
        when(models.selectOne(any())).thenReturn(model);
        var module = new AiModuleConfig();
        var resolver = new AiModelResolver(models, module);
        model.setInputPrice(new BigDecimal("0.10"));
        model.setOutputPrice(new BigDecimal("0.20"));
        var other = new AiModelConfig();
        org.springframework.beans.BeanUtils.copyProperties(model, other);
        other.setId(10L);
        other.setModelName("候选");
        when(models.selectById(10L)).thenReturn(other);
        var sets = session.getMapper(AiEvaluationSetMapper.class);
        var batches = session.getMapper(AiEvaluationBatchMapper.class);
        var items = session.getMapper(AiEvaluationItemMapper.class);
        var taskMapper = session.getMapper(AiAgentTaskMapper.class);
        var scenarios = new EvaluationScenarios(catalog, agents);
        overlay = new EvaluationOverlay(batches, configs, tenants, resolver, json, catalog);
        capabilities = new AgentCapabilityService(configs, agents, models, resolver, catalog,
                new ToolRegistry(List.of()), skills, tenants, new AgentProperties(), module, json, overlay);
        var store = managed(new EvaluationStore(tenants, sets, batches, items));
        var planner = new EvaluationPlanner(capabilities, scenarios, models, resolver, tenantSkills, overlay, json);
        var rules = new EvaluationRules(json);
        var reports = managed(new EvaluationReports(store, sets, batches, items, taskMapper, rules, json, scenarios));
        var handler = new EvaluationTask(store, planner, rules, llm, mock(AiUsageRecorder.class), json);
        var actor = mock(AgentTaskActor.class);
        doAnswer(call -> { login(7, 2, ALL); return null; }).when(actor).restore(71L, 7L);
        tasks = managed(new AgentTaskService(taskMapper, List.of(handler), actor, tenants, json, Runnable::run));
        var bindings = managed(new AiTenantSkillBindingService(agents, null, null, session.getMapper(AiTenantSkillBindingMapper.class),
                tenantSkills, tenants, json));
        var service = managed(new EvaluationService(store, reports, rules, planner, handler, tasks, sets, batches,
                items, agents, bindings, new AiSharedConfigAccess(tenants), json, scenarios));
        var proxy = new ProxyFactory(new AiEvaluationController(service, reports));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiEvaluationController) proxy.getProxy();
        when(llm.chatForDecision(any(), any(), isNull(), isNull(), eq(Duration.ofSeconds(12)))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            ChatRequest request = call.getArgument(0);
            assertTrue(request.getContent().contains(SAMPLE.mockResult()));
            assertFalse(request.getContent().contains("办结3件"));
            return answer(RIGHT);
        });
    }

    private <T> T managed(T target) {
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(advice);
        @SuppressWarnings("unchecked") T result = (T) proxy.getProxy();
        return result;
    }

    private void login(long tenant, int type, String... permissions) {
        var user = new UserContext();
        user.setUserId(71L);
        user.setTenantId(tenant);
        user.setAccountType(type);
        UserContext.set(user);
        TenantContextHolder.setTenantId(tenant);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("account", "", permissions));
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
        UserContext.clear();
    }


    private ChatResponse answer(String text) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(text);
        response.setInputTokens(100);
        response.setOutputTokens(50);
        return response;
    }

    private long save(Long previous, String name) {
        var data = new Dataset(name, "WORKFLOW", new Limits(100, 100, 0, 300, BigDecimal.ONE), List.of(SAMPLE));
        return api.save(new Save(previous, data, true)).getData();
    }

    private Report run(Ticket ticket) {
        tasks.dispatch();
        login(7, 2, ALL);
        var report = api.report(ticket.batchId()).getData();
        assertEquals("SUCCEEDED", report.batch().state(), () -> db.queryForList("SELECT status,message FROM ai_agent_task").toString());
        assertEquals(2, report.batch().completed());
        assertEquals(ticket, tasks.result(report.batch().taskId(), EvaluationTask.CODE));
        return report;
    }

    @Test
    void scenariosComeFromRegisteredEnabledAgentsAndKeepHistoricalLabels() {
        login(7, 1, "ai:evaluation:query");
        assertThrows(AccessDeniedException.class, api::scenarios);
        login(7, 1, "ai:evaluation:query", "ai:evaluation:edit");
        var scenes = api.scenarios().getData();
        assertEquals(List.of("WORKFLOW", "CONTRACT"), scenes.stream().map(EvaluationScenario::code).toList());
        assertEquals(List.of(5, 2), scenes.stream().map(s -> s.samples().size()).toList());
        assertThrows(AccessDeniedException.class, api::options);
        assertFalse(json.writeValueAsString(scenes).contains("secret-test-marker"));
        var limits = new Limits(100, 100, 0, 20000, null);
        for (var scene : scenes) {
            var data = new Dataset(scene.datasetName(), scene.code(), limits, scene.samples());
            long id = api.save(new Save(null, data, true)).getData();
            assertEquals(data, api.dataset(id).getData());
        }
        assertThrows(BusinessException.class, () -> api.save(new Save(null,
                new Dataset("伪造", "UNKNOWN", limits, List.of(SAMPLE)), true)));
        login(7, 2, ALL);
        long id = save(null, "历史记录");
        var report = run(api.start(new Start(id, businessId, CONFIG)).getData());
        db.update("UPDATE ai_agent_config SET status=0 WHERE id=?", businessId);
        assertEquals(List.of("CONTRACT"), api.scenarios().getData().stream().map(EvaluationScenario::code).toList());
        assertEquals(List.of("CONTRACT"), api.options().getData().agents().stream().map(Target::scenario).toList());
        assertThrows(BusinessException.class, () -> save(null, "未启用"));
        assertThrows(BusinessException.class, () -> api.start(new Start(id, businessId, CONFIG)));
        assertEquals("流程巡检", api.sets(1, 20).getData().records().getFirst().scenarioName());
        assertEquals("流程巡检", api.report(report.batch().id()).getData().batch().scenarioName());
        assertTrue(save(id, "保留旧版本的场景") > id);
        db.update("UPDATE ai_agent_config SET status=0");
        assertTrue(api.scenarios().getData().isEmpty());
    }

    @Test
    void distinguishesUnsupportedFactsFromStructureAndNeverDropsFailures() {
        var rules = new EvaluationRules(json);
        assertEquals("FORMAT", rules.grade(SAMPLE, RIGHT + "{}").outcome());
        assertEquals("FORMAT", rules.grade(SAMPLE, RIGHT.replace("{", "{\"next\":1,")).outcome());
        assertEquals("FACT", rules.grade(SAMPLE, RIGHT.replace("净减少 3 件", "净减少3件，办结了三件")).outcome());
        assertEquals("ACTION", rules.grade(SAMPLE, RIGHT.replace("核实新增量", "跟进")).outcome());
        assertEquals("EVIDENCE", rules.grade(SAMPLE, RIGHT.replace("12件", "11件")).outcome());
        long id = save(null, "流程巡检");
        doReturn(answer(RIGHT.replace("净减少 3 件", "办结 3 件"))).doThrow(new IllegalStateException("vendor-secret"))
                .when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        var ticket = api.start(new Start(id, businessId, CONFIG)).getData();
        var report = run(ticket);
        assertEquals("FACT", report.items().getFirst().outcome());
        assertEquals(1, report.base().structured());
        assertEquals(0, report.base().passed());
        assertEquals(1, report.candidate().failed());
        assertEquals(1, report.candidate().total());
        assertEquals(1, report.candidate().judged());
        assertEquals(0, report.candidate().usageCount());
        assertNull(report.candidate().cost());
        assertFalse(json.writeValueAsString(report).contains("secret"));
        long item = report.items().getFirst().id();
        api.review(ticket.batchId(), item, new Review("REJECT", "缺新增量，无法推断办结量"));
        assertThrows(BusinessException.class, () -> api.review(ticket.batchId(), item, new Review("ACCEPT", "覆盖")));
        assertEquals(1, api.report(ticket.batchId()).getData().base().rejected());
        assertThrows(BusinessException.class, () -> api.pilot(ticket.batchId(), new Pilot(businessId, report.plan().fingerprint(), "试点")));
    }

    @Test
    void frozenRerunsRecheckPermissionsTenantAndConfiguration() {
        long set = save(null, "流程");
        var first = api.start(new Start(set, businessId, CONFIG)).getData();
        assertThrows(BusinessException.class, () -> api.start(new Start(set, businessId, CONFIG)));
        assertEquals(1, api.batches(1, 20).getData().total());
        var report = run(first);
        save(set, "新版");
        assertThrows(BusinessException.class, () -> save(set, "并发修订"));
        assertEquals(2, api.sets(1, 1).getData().total());
        var rerun = run(api.rerun(first.batchId()).getData());
        assertEquals(report.plan(), rerun.plan());
        assertEquals(2, rerun.trend().size());
        assertEquals(1, rerun.batch().revision());
        assertEquals(150, rerun.base().tokens());
        assertEquals(0, new BigDecimal("0.02").compareTo(rerun.base().cost()));
        model.setApiEndpoint("changed");
        assertThrows(BusinessException.class, () -> api.rerun(first.batchId()));
        assertThrows(BusinessException.class, () -> api.start(new Start(set, businessId,
                new Choice("MODEL", 9L, 10L, "同时修改", null, null))));
        login(8, 1, ALL);
        assertEquals(0, api.sets(1, 20).getData().total());
        assertThrows(BusinessException.class, () -> api.report(first.batchId()));
        assertThrows(BusinessException.class, () -> api.dataset(set));
        login(7, 1, "ai:evaluation:query", "ai:evaluation:report");
        assertThrows(AccessDeniedException.class, () -> api.export(first.batchId()));
        assertThrows(AccessDeniedException.class, () -> api.rerun(first.batchId()));
        assertThrows(AccessDeniedException.class, () -> api.review(first.batchId(), 1, new Review("ACCEPT", "通过")));
        assertThrows(AccessDeniedException.class, () -> api.save(null));
    }

    @Test
    void contractFixtureCannotRunOnWorkflowAndMissingUsageBlocksPilot() {
        long target = db.queryForObject("SELECT id FROM ai_agent_config WHERE agent_code='contract-review'", Long.class);
        var sample = new Sample("期限缺失", "核对验收期限", "未约定验收期限", List.of("未约定"),
                List.of("自动验收"), "验收期限", "补充");
        var data = new Dataset("合同", "CONTRACT", new Limits(100, 100, 0, 500, BigDecimal.ONE), List.of(sample));
        long id = api.save(new Save(null, data, true)).getData();
        assertThrows(BusinessException.class, () -> api.start(new Start(id, businessId, CONFIG)));
        var answer = answer("""
                {"summary":"未约定","evidence":"未约定验收期限","next":"补充条款"}""");
        answer.setInputTokens(0);
        answer.setOutputTokens(0);
        doReturn(answer).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        var report = run(api.start(new Start(id, target, CONFIG)).getData());
        assertEquals(1, report.candidate().passed());
        assertEquals(0, report.candidate().usageCount());
        assertNull(report.candidate().cost());
        assertTrue(report.blockers().contains("候选用量不完整"));
        assertTrue(report.blockers().contains("候选费用未知或超出上限"));
    }

    @Test
    void cancelledTaskNeverStoresLateResponseAndPreservesSavedSide() {
        long set = save(null, "取消测试");
        var ticket = api.start(new Start(set, businessId, CONFIG)).getData();
        long taskId = api.report(ticket.batchId()).getData().batch().taskId();
        doReturn(answer(RIGHT)).doAnswer(invocation -> {
            tasks.cancel(taskId);
            return answer("迟到响应");
        }).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        tasks.dispatch();
        login(7, 2, ALL);
        var report = api.report(ticket.batchId()).getData();
        assertEquals("CANCELLED", report.batch().state());
        assertEquals(1, report.batch().completed());
        assertEquals(1, report.items().size());
        assertEquals("BASE", report.items().getFirst().side());
        assertEquals(0, report.candidate().judged());
        assertEquals(1, report.candidate().total());
        assertTrue(report.trend().isEmpty());
    }

    @Test
    void approvedPilotIsTenantScopedAndRollbackOnlyAffectsFutureRequests() {
        long set = save(null, "积压");
        for (Choice choice : List.of(CONFIG, new Choice("MODEL", 9L, 10L, null, null, null),
                new Choice("SKILL", null, null, null, null, "builtin:action-list@1"))) {
            var report = run(api.start(new Start(set, businessId, choice)).getData());
            var pilot = new Pilot(businessId, report.plan().fingerprint(), "核对过样本");
            long id = report.batch().id();
            assertThrows(BusinessException.class, () -> api.pilot(id, pilot));
            report.items().forEach(i -> api.review(id, i.id(), new Review("ACCEPT", "与证据一致")));
            assertTrue(api.export(id).getData().blockers().isEmpty());
            api.pilot(id, pilot);
            var inFlight = configs.getById(businessId);
            overlay.applyTo(inFlight);
            var live = capabilities.preview(businessId, null, false);
            assertEquals("SKILL".equals(choice.factor()) ? 1 : 0, live.skillCount());
            login(8, 1, ALL);
            var other = configs.getById(businessId);
            overlay.applyTo(other);
            assertEquals(configs.revision(configs.getById(businessId)), configs.revision(other));
            login(7, 2, ALL);
            api.rollback(id, pilot);
            var next = configs.getById(businessId);
            overlay.applyTo(next);
            assertEquals(configs.revision(other), configs.revision(next));
            if ("CONFIG".equals(choice.factor())) assertTrue(inFlight.getSystemPrompt().contains("说明统计口径"));
            if ("MODEL".equals(choice.factor())) assertTrue(inFlight.getModelBindings().contains("10"));
            if ("SKILL".equals(choice.factor())) assertTrue(capabilities.preview(businessId, null, false).inherited());
            assertEquals("REVERTED", api.report(id).getData().batch().pilotState());
            assertThrows(BusinessException.class, () -> api.pilot(id, pilot));
        }
    }
}
