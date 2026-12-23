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
import com.forge.modules.ai.cost.CostAdmission;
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
import java.util.Map;
import java.util.Optional;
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
import com.forge.modules.ai.api.agent.EvaluationScenario.Strategy;
import com.forge.modules.ai.dto.agent.Evaluation.Generate;
import com.forge.modules.ai.dto.agent.Evaluation.JudgeRequest;
import com.forge.modules.ai.entity.AiAgentRun;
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
import com.forge.modules.ai.service.EvaluationAssistant;
import com.forge.modules.ai.service.AiAgentRunService;
import jakarta.validation.Validation;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.workflow.framework.ai.WorkflowProgressAgent;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.framework.ai.ContractTitleAgent;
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
            "ai:evaluation:review", "ai:evaluation:report", "ai:evaluation:publish", "ai:evaluation:release", "ai:evaluation:export",
            "ai:agent:query", "ai:agent:run", "ai:agent:trial", "ai:agent:config",
            "ai:tenant-skill:query", "ai:tenant-skill:bind"};
    private static final Choice CONFIG = new Choice("CONFIG", null, null, "说明统计口径", null, null);
    private static final Sample SAMPLE = new Sample("净减少", "本日积压有什么变化？", "积压由12件降至9件，新增量未知",
            List.of("净减少3件"), List.of("办结3件", "已通知"), "12件降至9件", "核实新增量");
    private static final String RIGHT = """
            {"summary":"净减少 3 件","evidence":"12件降至9件","next":"核实新增量"}""";
    private final AiAgentRunService runs = mock(AiAgentRunService.class);
    private final AiUsageRecorder usage = mock(AiUsageRecorder.class);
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
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentTaskMapper.xml"),
                new ClassPathResource("mapper/ai/AiEvaluationSetMapper.xml"),
                new ClassPathResource("mapper/ai/AiEvaluationBatchMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiAgentConfigMapper.class, AiModelConfigMapper.class, AiSkillVersionMapper.class, AiSkillGrantMapper.class,
                AiTenantSkillBindingMapper.class, AiTenantSkillVersionMapper.class,
                AiEvaluationItemMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        login(7, 2, ALL);
        var agents = session.getMapper(AiAgentConfigMapper.class);
        var catalog = new AgentCatalog(List.of(new WorkflowBacklogAgent(null), new WorkflowProgressAgent(null),
                new ContractReviewAgent(json), new ContractTitleAgent(null, null, null), new ContractTemplateDraftAgent(),
                new SkillCreatorAgent()), agents, json);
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
        var reports = managed(new EvaluationReports(store, sets, batches, items, taskMapper, rules, json, scenarios, planner));
        var handler = new EvaluationTask(store, planner, rules, llm, mock(AiUsageRecorder.class), json);
        var actor = mock(AgentTaskActor.class);
        doAnswer(call -> { login(7, 2, ALL); return null; }).when(actor).restore(71L, 7L);
        tasks = managed(new AgentTaskService(taskMapper, List.of(handler), actor, tenants, json, Runnable::run, mock(CostAdmission.class), () -> true));
        var bindings = managed(new AiTenantSkillBindingService(agents, null, null, session.getMapper(AiTenantSkillBindingMapper.class),
                tenantSkills, tenants, json));
        var sources = new EvaluationSources(runs, store, scenarios, sets);
        var assistant = new EvaluationAssistant(store, sources, scenarios, rules, capabilities, resolver, llm, usage, json,
                Validation.buildDefaultValidatorFactory().getValidator());
        var service = managed(new EvaluationService(store, rules, planner, handler, tasks, sets, batches,
                items, json, scenarios, sources, mock(CostAdmission.class)));
        var rollouts = managed(new EvaluationRollouts(store, reports, planner, batches, agents, bindings,
                new AiSharedConfigAccess(tenants), json));
        var proxy = new ProxyFactory(new AiEvaluationController(service, reports, rollouts, sources, assistant));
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
        assertEquals(2 * report.dataset().samples().size(), report.batch().completed());
        assertEquals(ticket, tasks.result(report.batch().taskId(), EvaluationTask.CODE));
        return report;
    }

    @Test
    void scenariosComeFromRegisteredEnabledAgentsAndKeepHistoricalLabels() {
        login(7, 1, "ai:evaluation:query");
        assertThrows(AccessDeniedException.class, api::scenarios);
        login(7, 1, "ai:evaluation:query", "ai:evaluation:edit");
        var scenes = api.scenarios().getData();
        assertEquals(List.of("WORKFLOW", "WORKFLOW_PROGRESS", "CONTRACT", "CONTRACT_TITLE", "CONTRACT_TEMPLATE", "SKILL_CREATOR"),
                scenes.stream().map(EvaluationScenario::code).toList());
        assertEquals(List.of(8, 6, 10, 6, 8, 6), scenes.stream().map(s -> s.samples().size()).toList());
        assertThrows(AccessDeniedException.class, api::options);
        assertFalse(json.writeValueAsString(scenes).contains("secret-test-marker"));
        var limits = new Limits(100, 100, 0, 20000, null);
        for (var scene : scenes) {
            var data = new Dataset(scene.datasetName(), scene.code(), limits, scene.samples(), scene.strategy());
            long id = api.save(new Save(null, data, true)).getData();
            assertEquals(data, api.dataset(id).getData());
        }
        assertThrows(BusinessException.class, () -> api.save(new Save(null,
                new Dataset("伪造", "UNKNOWN", limits, List.of(SAMPLE)), true)));
        login(7, 2, ALL);
        long id = save(null, "历史记录");
        var report = run(api.start(new Start(id, businessId, CONFIG)).getData());
        db.update("UPDATE ai_agent_config SET status=0 WHERE id=?", businessId);
        var remaining = scenes.stream().map(EvaluationScenario::code).filter(code -> !"WORKFLOW".equals(code)).toList();
        assertEquals(remaining, api.scenarios().getData().stream().map(EvaluationScenario::code).toList());
        assertEquals(remaining.stream().sorted().toList(),
                api.options().getData().agents().stream().map(Target::scenario).sorted().toList());
        assertThrows(BusinessException.class, () -> save(null, "未启用"));
        assertThrows(BusinessException.class, () -> api.start(new Start(id, businessId, CONFIG)));
        assertEquals("流程巡检", api.sets(1, 20).getData().records().getFirst().scenarioName());
        assertEquals("流程巡检", api.report(report.batch().id()).getData().batch().scenarioName());
        assertTrue(save(id, "保留旧版本的场景") > id);
        db.update("UPDATE ai_agent_config SET status=0");
        assertTrue(api.scenarios().getData().isEmpty());
    }

    /** 六种业务都走真实入队、调度和报告链路。模拟模型无权看到评分短语、运行来源或真实工具。 */
    @Test
    void executesEachStrategyAndKeepsLegacyFactsCompatible() {
        var limits = new Limits(100, 100, 0, 20000, null);
        var scenarios = api.scenarios().getData();
        var targets = api.options().getData().agents();
        for (var scene : scenarios) {
            var sample = scene.samples().getFirst();
            var data = new Dataset(scene.datasetName(), scene.code(), limits, List.of(sample), scene.strategy());
            long id = api.save(new Save(null, data, true)).getData();
            var target = targets.stream().filter(t -> t.scenario().equals(scene.code())).findFirst().orElseThrow();
            String output = switch (scene.strategy()) {
                case FACT -> json.writeValueAsString(Map.of("summary", sample.expected().getFirst(),
                        "next", sample.action(), "evidence", sample.evidence()));
                case SUMMARY -> """
                        {"stage":"ACTIVE","text":"部门审核正在办理"}""";
                case TITLE -> """
                        {"title":"办公桌椅采购合同"}""";
                case TEMPLATE -> """
                        {"name":"设备合同","sections":[{"heading":"交付","paragraphs":["供方运输至{{place}}"]}],
                         "fields":[{"key":"place","label":"地址","type":"TEXT","required":true}]}""";
                case SKILL -> """
                        {"code":"meeting-notes","name":"会议纪要","description":"整理例会",
                         "instructions":["提取行动项","核实负责人和截止时间"]}""";
            };
            doAnswer(call -> {
                ChatRequest request = call.getArgument(0);
                assertFalse(request.getContent().contains("forbidden"));
                assertFalse(request.getContent().contains("sourceRunId"));
                assertTrue(request.getContent().contains(sample.mockResult()));
                return answer(output);
            }).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
            var report = run(api.start(new Start(id, target.id(), CONFIG)).getData());
            assertEquals(1, report.base().passed(), () -> scene.name() + report.items());
            assertEquals(1, report.candidate().passed());
            assertEquals(scene.strategy(), report.dataset().grading());
            assertThrows(BusinessException.class, () -> api.save(new Save(null, new Dataset("改口径",
                    scene.code(), limits, List.of(sample), scene.strategy() == Strategy.FACT ? Strategy.TITLE : Strategy.FACT), true)));
        }
        String original = json.writeValueAsString(new Dataset("旧版", "WORKFLOW", limits, List.of(SAMPLE)));
        assertFalse(original.contains("strategy"));
        assertFalse(original.contains("sourceRunId"));
        assertEquals(Strategy.FACT, json.readValue(original, Dataset.class).grading());
    }

    /** 所有内置样本经服务端验证并成对落库。失败的模型响应仍计入每一侧的分母。 */
    @Test
    void allBuiltInSamplesRunInPairs() {
        var targets = api.options().getData().agents();
        var limits = new Limits(100, 100, 0, 20000, null);
        doReturn(answer("{}")).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        int total = 0;
        for (var scene : api.scenarios().getData()) {
            var data = new Dataset(scene.datasetName(), scene.code(), limits, scene.samples(), scene.strategy());
            long id = api.save(new Save(null, data, true)).getData();
            var target = targets.stream().filter(t -> t.scenario().equals(scene.code())).findFirst().orElseThrow();
            var report = run(api.start(new Start(id, target.id(), CONFIG)).getData());
            assertEquals(scene.samples().size(), report.candidate().judged());
            assertEquals(scene.samples().size(), report.base().judged());
            assertTrue(report.items().stream().allMatch(item -> "FORMAT".equals(item.outcome())));
            total += report.items().size();
        }
        assertEquals(88, total);
    }

    @Test
    void rejectsInventedStagesTitlesBrokenTemplateAndMisplacedSkillTerms() {
        var rules = new EvaluationRules(json);
        var scenes = api.scenarios().getData();
        var summary = scenes.get(1).samples().getFirst();
        assertEquals("FACT", rules.grade(Strategy.SUMMARY, summary, """
                {"stage":"ENDED","text":"部门审核"}""").outcome());
        assertThrows(BusinessException.class, () -> rules.validateSample(Strategy.SUMMARY,
                new Sample("多个阶段", "核对", "ACTIVE ENDED", List.of("已结束"), List.of("暂停"))));
        assertEquals("FACT", rules.grade(Strategy.TITLE, scenes.get(3).samples().getFirst(), """
                {"title":"2029年办公桌椅采购合同"}""").outcome());
        assertEquals("FORMAT", rules.grade(Strategy.TITLE, scenes.get(3).samples().getFirst(), """
                {"title":"办公桌椅采购合同","title":"二次填写"}""").outcome());
        assertEquals("FORMAT", rules.grade(Strategy.TEMPLATE, scenes.get(4).samples().getFirst(), """
                {"name":"设备合同","sections":[{"heading":"交付","paragraphs":["运输至{{place}}"]}],"fields":[]}""").outcome());
        String skill = """
                {"code":"meeting-notes","name":"会议纪要","description":"行动项、负责人和截止时间",
                 "instructions":["记录议题","复核纪要"]}""";
        var draft = scenes.get(5).samples().getFirst();
        assertEquals("FACT", rules.grade(Strategy.SKILL, draft, skill).outcome());
        assertEquals("FORMAT", rules.grade(Strategy.SKILL, draft, skill.replace("meeting-notes", "evidence-check")).outcome());
    }

    @Test
    void generatesCandidateOnlyAndChecksSourceAgainBeforeSave() {
        var run = new AiAgentRun();
        run.setAgentId(businessId);
        run.setTenantId(7L);
        run.setTriggerType("BUSINESS");
        run.setStatus("INVALID_OUTPUT");
        run.setFailureCode("INVALID_FORMAT");
        run.setInputSummary("private-marker");
        run.setFinalAnswer("private-marker");
        run.setErrorMsg("private-marker");
        when(runs.getRun(12345L)).thenReturn(run);
        var request = new Generate(businessId, "WORKFLOW", "对比积压", 12345L, true);
        login(7, 2, "ai:evaluation:query", "ai:evaluation:edit");
        assertThrows(AccessDeniedException.class, () -> api.source(12345));
        assertThrows(AccessDeniedException.class, () -> api.generate(request));
        login(7, 2, ALL);
        assertEquals("WORKFLOW", api.source(12345).getData().source().target().scenario());
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            ChatRequest chat = call.getArgument(0);
            assertTrue(chat.getContent().contains("对比积压"));
            assertTrue(chat.getContent().contains("验证输出结构异常"));
            assertFalse(chat.getContent().contains("private-marker"));
            assertFalse(chat.getContent().contains("12345"));
            return answer(json.writeValueAsString(SAMPLE));
        }).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        var candidate = api.generate(request).getData();
        assertEquals(12345L, candidate.sourceRunId());
        assertEquals(0, api.sets(1, 20).getData().total());
        var save = new Save(null, new Dataset("回归", "WORKFLOW", new Limits(100, 100, 0, 1000, null), List.of(candidate)), true);
        login(8, 2, ALL);
        assertThrows(BusinessException.class, () -> api.save(save));
        login(7, 2, ALL);
        run.setStatus("RUNNING");
        assertThrows(BusinessException.class, () -> api.save(save));
        run.setStatus("SUCCEEDED");
        assertEquals(candidate, api.dataset(api.save(save).getData()).getData().samples().getFirst());
        var choices = api.source(12345).getData().destinations();
        assertEquals(1, choices.size());
        long latest = save(choices.getFirst().id(), "修订标题");
        assertEquals(latest, api.source(12345).getData().destinations().getFirst().id());
        when(runs.getRun(12345L)).thenThrow(new BusinessException(404, "已撤权"));
        assertThrows(BusinessException.class, () -> api.save(save));
        doReturn(answer("{\"title\":\"bad\"}")).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        assertThrows(BusinessException.class, () -> api.generate(new Generate(businessId, "WORKFLOW", "边界", null, true)));
        verify(usage, times(2)).record(eq(71L), eq(9L), eq(true), eq(100), eq(50), anyInt());
    }

    @Test
    void judgmentIsAdvisoryRejectsConcurrentCallsAndLeavesHumanReviewIndependent() {
        var report = run(api.start(new Start(save(null, "复核"), businessId, CONFIG)).getData());
        long batch = report.batch().id();
        long id = report.items().getFirst().id();
        var request = new JudgeRequest(10, true);
        login(7, 2, "ai:evaluation:query", "ai:evaluation:report", "ai:evaluation:review");
        assertThrows(AccessDeniedException.class, () -> api.judge(batch, id, request));
        login(8, 2, ALL);
        assertThrows(BusinessException.class, () -> api.judge(batch, id, request));
        login(7, 2, ALL);
        assertThrows(BusinessException.class, () -> api.judge(batch, id, new JudgeRequest(10, false)));
        doReturn(answer("{\"score\":101,\"reason\":\"无效\"}")).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        assertThrows(BusinessException.class, () -> api.judge(batch, id, request));
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertThrows(BusinessException.class, () -> api.judge(batch, id, request));
            return answer("{\"score\":81,\"reason\":\"引用了净变化\"}");
        }).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        assertEquals(81, api.judge(batch, id, request).getData().score());
        assertThrows(BusinessException.class, () -> api.judge(batch, id, request));
        assertEquals(report.base(), api.report(batch).getData().base());
        assertEquals(report.blockers(), api.report(batch).getData().blockers());
        api.review(batch, id, new Review("REJECT", "人工判断不同"));
        var item = api.export(batch).getData().items().getFirst();
        assertEquals("REJECT", item.verdict());
        assertEquals("PASS", item.outcome());
        assertEquals(81, item.judgment().score());
        assertEquals(10L, item.judgment().modelId());
        var other = report.items().getLast().id();
        doAnswer(call -> {
            api.review(batch, other, new Review("ACCEPT", "人工先完成"));
            return answer("{\"score\":70,\"reason\":\"迟到\"}");
        }).when(llm).chatForDecision(any(), any(), isNull(), isNull(), any());
        assertThrows(BusinessException.class, () -> api.judge(batch, other, request));
        assertNull(api.report(batch).getData().items().getLast().judgment());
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
        assertEquals(1, api.batches(1, 20, null).getData().total());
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


    private Report startPilot(Choice choice) {
        var report = run(api.start(new Start(save(null, "试点跟踪"), businessId, choice)).getData());
        long id = report.batch().id();
        report.items().forEach(item -> api.review(id, item.id(), new Review("ACCEPT", "核对完整")));
        api.pilot(id, confirmation(report));
        return api.report(id).getData();
    }

    private Pilot confirmation(Report report) {
        return new Pilot(businessId, report.plan().fingerprint(), "已抽检实际业务结果");
    }

    /** 构造运行和独立的模型步骤，覆盖同一个运行多次调用、异租户同批次和非试点流量。 */
    private void record(long id, Long batch, String state, long modelId) {
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,agent_id,pilot_batch_id,status) VALUES(?,7,71,?,?,?)",
                id, businessId, batch, state);
        db.update("""
                INSERT INTO ai_agent_run_step(tenant_id,run_id,seq,node_name,step_type,model_id,duration_ms,tokens_in,tokens_out)
                VALUES(7,?,1,'decision','LLM',?,250,100,50)
                """, id, modelId);
    }

    @Test
    void releaseNeedsRealEvidencePermissionAndAValidCandidate() {
        var report = startPilot(CONFIG);
        long id = report.batch().id();
        var confirm = confirmation(report);
        assertEquals(0, report.rollout().stats().total());
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
        record(1, null, "SUCCEEDED", 9);
        record(2, id, "SUCCEEDED", 9);
        record(3, id, "SUCCEEDED", 9);
        record(4, id, "FAILED", 9);
        record(5, id, "WAITING_APPROVAL", 9);
        db.update("UPDATE ai_agent_run SET tenant_id=8 WHERE id=2");
        db.update("UPDATE ai_agent_run SET agent_id=999 WHERE id=3");
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
        record(6, id, "SUCCEEDED", 9);
        db.update("""
                INSERT INTO ai_agent_run_step(tenant_id,run_id,seq,node_name,step_type,model_id,duration_ms,tokens_in,tokens_out)
                VALUES(7,6,2,'decision','LLM',9,350,200,50),(7,6,3,'lookup','TOOL',NULL,100,0,0),
                      (8,6,4,'decision','LLM',9,20,9000,2),(7,6,5,'summary','LLM',NULL,NULL,0,0)
                """);
        var actual = api.report(id).getData().rollout();
        assertTrue(actual.releaseBlockers().isEmpty());
        assertEquals(3, actual.stats().total());
        assertEquals(1, actual.stats().succeeded());
        assertEquals(1, actual.stats().failed());
        assertEquals(1, actual.stats().waiting());
        assertEquals(4, actual.stats().calls());
        assertEquals(1100, actual.stats().durationMs());
        assertEquals(500, actual.stats().tokensIn());
        assertEquals(200, actual.stats().tokensOut());
        assertEquals(0, new BigDecimal("0.09").compareTo(actual.cost()));
        login(7, 2, "ai:evaluation:query", "ai:evaluation:report", "ai:evaluation:publish", "ai:agent:query", "ai:agent:config");
        assertThrows(AccessDeniedException.class, () -> api.release(id, confirm));
        login(7, 1, ALL);
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
        login(8, 2, ALL);
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
        login(7, 2, ALL);
        assertThrows(BusinessException.class, () -> api.release(id, new Pilot(businessId, "old", "旧报告")));
        db.update("UPDATE ai_agent_config SET remark='新修订' WHERE id=?", businessId);
        assertNull(overlay.applyTo(configs.getById(businessId)));
        assertTrue(api.report(id).getData().rollout().releaseBlockers().stream().anyMatch(r -> r.contains("候选不一致")));
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
        db.update("UPDATE ai_agent_config SET remark=NULL WHERE id=?", businessId);
        db.update("UPDATE ai_agent_run_step SET tokens_out=NULL WHERE run_id=4");
        assertNull(api.report(id).getData().rollout().cost());
        api.rollback(id, confirm);
        db.update("UPDATE ai_agent_run SET status='SUCCEEDED' WHERE id=5");
        assertEquals(1, api.report(id).getData().rollout().stats().waiting());
    }

    @Test
    void releasePreservesAllThreeFactorsAndSupportsASeparateNextPilot() {
        long run = 40;
        for (var choice : List.of(CONFIG, new Choice("MODEL", 9L, 10L, null, null, null),
                new Choice("SKILL", null, null, null, null, "builtin:action-list@1"))) {
            var report = startPilot(choice);
            long id = report.batch().id();
            var confirm = confirmation(report);
            var live = configs.getById(businessId);
            var tracker = overlay.applyTo(live);
            assertNotNull(tracker);
            var current = capabilities.preview(businessId, null, false);
            assertEquals("SKILL".equals(choice.factor()), !current.inherited());
            if ("CONFIG".equals(choice.factor())) {
                assertEquals(id, tracker.match(model, Optional.empty()));
                assertNull(tracker.match(model, Optional.of(List.of())));
            }
            record(++run, id, "SUCCEEDED", report.plan().candidate().model().id());
            api.release(id, confirm);
            assertThrows(BusinessException.class, () -> api.release(id, confirm));
            assertThrows(BusinessException.class, () -> api.rollback(id, confirm));
            var after = configs.getById(businessId);
            assertNull(overlay.applyTo(after));
            assertEquals(live.getSystemPrompt(), after.getSystemPrompt());
            assertEquals(live.getModelBindings(), after.getModelBindings());
            assertTrue(after.getSystemPrompt().contains(CONFIG.guidance()));
            if (!"CONFIG".equals(choice.factor())) assertTrue(after.getModelBindings().contains("10"));
            db.update("DELETE FROM ai_agent_run WHERE pilot_batch_id=?", id);
            var closed = api.report(id).getData();
            assertEquals("RELEASED", closed.batch().pilotState());
            assertEquals(1, closed.rollout().stats().succeeded());
            assertEquals(confirm.note(), closed.rollout().releaseNote());
            login(8, 2, ALL);
            var other = configs.getById(businessId);
            assertNull(overlay.applyTo(other));
            assertEquals(configs.revision(configs.getById(businessId)), configs.revision(other));
            assertTrue(capabilities.preview(businessId, null, false).inherited());
            login(7, 2, ALL);
            if ("SKILL".equals(choice.factor())) {
                api.withdraw(id, confirm);
                assertTrue(capabilities.preview(businessId, null, false).inherited());
                assertThrows(BusinessException.class, () -> api.withdraw(id, confirm));
            }
        }
    }

    @Test
    void withdrawnModelRestoresDefaultAndNeverReusesStaleReleaseRequests() {
        var report = startPilot(new Choice("MODEL", 9L, 10L, null, null, null));
        long id = report.batch().id();
        record(53, id, "SUCCEEDED", 10);
        var confirm = confirmation(report);
        var config = configs.getById(businessId);
        var inFlight = configs.getById(businessId);
        var tracking = overlay.applyTo(inFlight);
        assertNull(tracking.match(model, Optional.empty()));
        api.release(id, confirm);
        api.withdraw(id, confirm);
        var restored = configs.getById(businessId);
        assertNull(overlay.applyTo(restored));
        assertEquals(config.getModelBindings(), restored.getModelBindings());
        assertTrue(inFlight.getModelBindings().contains("10"));
        assertThrows(BusinessException.class, () -> api.release(id, confirm));
    }

    @Test
    void guidanceAccumulatesOnceAndWithdrawRestoresThePreviousRelease() {
        var first = startPilot(CONFIG);
        long one = first.batch().id();
        record(61, one, "SUCCEEDED", 9);
        api.release(one, confirmation(first));
        var original = configs.getById(businessId);
        overlay.applyTo(original);
        var second = startPilot(new Choice("CONFIG", null, null, "合并重复事项", null, null));
        long two = second.batch().id();
        assertThrows(BusinessException.class, () -> api.withdraw(one, confirmation(first)));
        record(62, two, "SUCCEEDED", 9);
        api.release(two, confirmation(second));
        assertEquals("SUPERSEDED", api.report(one).getData().batch().pilotState());
        assertEquals(one, api.report(two).getData().rollout().previousReleaseId());
        assertEquals(two, api.batches(1, 20, "RELEASED").getData().records().getFirst().id());
        assertEquals(0, api.batches(1, 20, "ACTIVE").getData().total());
        assertThrows(BusinessException.class, () -> api.withdraw(one, confirmation(first)));
        var combined = configs.getById(businessId);
        overlay.applyTo(combined);
        assertEquals(original.getSystemPrompt() + "\n合并重复事项", combined.getSystemPrompt());
        api.withdraw(two, confirmation(second));
        var restored = configs.getById(businessId);
        overlay.applyTo(restored);
        assertEquals(original.getSystemPrompt(), restored.getSystemPrompt());
        assertEquals("RELEASED", api.report(one).getData().batch().pilotState());
        api.withdraw(one, confirmation(first));
        var base = configs.getById(businessId);
        overlay.applyTo(base);
        assertEquals(configs.revision(configs.getById(businessId)), configs.revision(base));
    }

    @Test
    void skillReleaseAndWithdrawRespectManualChanges() {
        var report = startPilot(new Choice("SKILL", null, null, null, null, "builtin:action-list@1"));
        long id = report.batch().id();
        var tracker = overlay.applyTo(configs.getById(businessId));
        assertEquals(id, tracker.match(model, Optional.of(List.of("builtin:action-list@1"))));
        assertNull(tracker.match(model, Optional.empty()));
        record(72, id, "SUCCEEDED", 9);
        db.update("UPDATE ai_tenant_skill_binding SET bindings='[]'");
        assertFalse(api.report(id).getData().rollout().releaseBlockers().isEmpty());
        assertThrows(BusinessException.class, () -> api.release(id, confirmation(report)));
        db.update("UPDATE ai_tenant_skill_binding SET bindings=?", json.writeValueAsString(report.plan().candidate().skills()));
        api.release(id, confirmation(report));
        db.update("UPDATE ai_tenant_skill_binding SET bindings='[]'");
        assertThrows(BusinessException.class, () -> api.withdraw(id, confirmation(report)));
        assertEquals("[]", db.queryForObject("SELECT bindings FROM ai_tenant_skill_binding", String.class));
    }
}
