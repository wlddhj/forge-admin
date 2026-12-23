package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.conditions.update.LambdaUpdateChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.command.AgentOperationWorker;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRunLifecycle;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.agent.kernel.AgentRuntimeImpl;
import com.forge.modules.ai.agent.lifecycle.AiDataCleanupMapper;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.task.AgentTaskService;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.controller.admin.AiAgentTaskController;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTaskMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentRunService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import com.forge.modules.contract.controller.admin.ContractContractController;
import com.forge.modules.contract.controller.admin.ContractReviewController;
import com.forge.modules.contract.controller.admin.ContractTemplateController;
import com.forge.modules.contract.dto.ContractDtos;
import com.forge.modules.contract.dto.TemplateDtos;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.entity.CtTemplate;
import com.forge.modules.contract.framework.ai.ContractDraftTaskDefinition;
import com.forge.modules.contract.framework.ai.ContractLongDraftService;
import com.forge.modules.contract.framework.ai.ContractReferenceClauses;
import com.forge.modules.contract.framework.ai.ContractReviewAgent;
import com.forge.modules.contract.framework.ai.ContractReviewSource;
import com.forge.modules.contract.framework.ai.ContractReviewTaskDefinition;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.framework.ai.ContractTitleAgent;
import com.forge.modules.contract.framework.pdf.ContractReviewReportPdf;
import com.forge.modules.contract.framework.pdf.OpenHtmlToPdfClient;
import com.forge.modules.contract.mapper.CtCategoryMapper;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.mapper.CtTemplateMapper;
import com.forge.modules.contract.mapper.CtTemplateVersionMapper;
import com.forge.modules.contract.service.ContractDraftTaskService;
import com.forge.modules.contract.service.impl.ContractTemplateServiceImpl;
import com.forge.modules.system.dto.user.CachedUserAuth;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.mapper.SysAttachmentMapper;
import com.forge.modules.system.service.SysAttachmentService;
import com.forge.modules.system.service.SysUserService;
import com.forge.modules.system.service.UserAuthCacheService;
import com.forge.modules.workflow.controller.admin.WfBatchDiagnosisController;
import com.forge.modules.workflow.controller.admin.WfProcessInstanceController;
import com.forge.modules.workflow.dto.instance.ApprovalDetailResponse;
import com.forge.modules.workflow.dto.instance.InstanceDiagnosisResponse;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.entity.WfCallbackRecord;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.framework.ai.WorkflowBatchDiagnosisTask;
import com.forge.modules.workflow.framework.ai.WorkflowDiagnosisAgentAdapter;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent;
import com.forge.modules.workflow.framework.ai.WorkflowProgressAgent;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Material;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent;
import com.forge.modules.workflow.mapper.WfBusinessCallbackMapper;
import com.forge.modules.workflow.mapper.WfCallbackRecordMapper;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import com.forge.modules.workflow.service.impl.WfProcessDiagnosisServiceImpl;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 合同入口、真实编排、租户 SQL、待办事务及重启恢复串测。用确定性模型响应验证业务写入边界。 */
public class BusinessAgentIntegrationTest {
    private boolean businessEnabled = true;
    private static final long OWNER = 9007199254740993L;
    private static final long REQUESTER = 71;
    private static final long TENANT = 7;
    private static final long CATEGORY = 17;
    private final TenantProperties tenants = new TenantProperties();
    private final SysUserService users = mock(SysUserService.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final EvaluationOverlay overlay = mock(EvaluationOverlay.class);
    private final NativeToolCalling nativeTools = mock(NativeToolCalling.class);
    private final SysUser requester = user(REQUESTER);
    private final JsonMapper json;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private AiAgentConfigMapper configs;
    private AgentSkillCatalog skills;
    private AiAgentOperationMapper operations;
    private AiAgentRunMapper runs;
    private AiAgentTodoMapper todos;
    private CtContractMapper contracts;
    private ContractTitleAgent agent;
    private WorkflowDiagnosisAgentAdapter diagnosis;
    private final WorkflowFormAgent formAgent = new WorkflowFormAgent();
    private final WorkflowProcessFinderAgent finderAgent = new WorkflowProcessFinderAgent();
    private final WorkflowFormReviewAgent formReviewAgent = new WorkflowFormReviewAgent();
    private AgentCatalog catalog;
    private final SkillCreatorAgent creator = new SkillCreatorAgent();
    private AgentRuntime runtime;
    private AgentOperationService commands;
    private ContractContractController controller;
    private ContractReviewController reviewController;
    private ContractTemplateController templates;
    private ContractReferenceClauses clauseSearch;
    private AgentTaskService tasks;
    private AiDataCleanupMapper cleanup;
    private AiAgentTaskController sharedTasks;
    private WfBatchDiagnosisController workflowBatches;
    private WfProcessInstanceController workflowController;
    private final WfProcessInstanceService workflowInstances = mock(WfProcessInstanceService.class);
    private final WfCallbackRecordMapper callbackRecords = mock(WfCallbackRecordMapper.class);
    private final UserAuthCacheService workerAuth = mock(UserAuthCacheService.class);
    private final Queue<Runnable> pendingDraftWork = new ConcurrentLinkedQueue<>();
    private AiAgentRunService inbox;
    private AiModelConfig decisionModel;
    private long contractId;

    public BusinessAgentIntegrationTest() {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        json = builder.build();
    }

    /** H2 缺少 JSON_CONTAINS。按 MySQL 数字类型比较，能捕获 ID 被 Web 序列化器写成字符串的问题。 */
    public static boolean containsId(String array, String id) {
        if (array == null) { return false; }
        return JsonMapper.shared().readTree(array).valueStream()
                .anyMatch(n -> n.isIntegralNumber() && n.longValue() == Long.parseLong(id));
    }

    @BeforeEach
    void prepare() throws Exception {
        loginDraftOwner();
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(ds);
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill", "ai_skill_version", "ai_skill_audit"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentOperationMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentTaskMapper.xml"), new ClassPathResource("mapper/ai/AiDataCleanupMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiSkillVersionMapper.class);
        session.getConfiguration().addMapper(AiSkillGrantMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillBindingMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillVersionMapper.class);
        for (Class<?> type : List.of(CtContractMapper.class, CtCategoryMapper.class, CtTemplateMapper.class,
                CtTemplateVersionMapper.class, SysAttachmentMapper.class, AiAgentConfigMapper.class, AiAgentRunMapper.class,
                AiAgentTodoMapper.class, AiAgentRunStepMapper.class, WfCallbackRecordMapper.class, WfBusinessCallbackMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        operations = session.getMapper(AiAgentOperationMapper.class);
        cleanup = session.getMapper(AiDataCleanupMapper.class);
        contracts = session.getMapper(CtContractMapper.class);
        todos = session.getMapper(AiAgentTodoMapper.class);
        runs = session.getMapper(AiAgentRunMapper.class);
        configs = session.getMapper(AiAgentConfigMapper.class);
        var versions = session.getMapper(AiSkillVersionMapper.class);
        skills = new AgentSkillCatalog(versions, new TenantSkillCatalog(versions,
                session.getMapper(AiTenantSkillVersionMapper.class), session.getMapper(AiSkillGrantMapper.class),
                session.getMapper(AiTenantSkillBindingMapper.class), tenants, json));
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        var attachments = mock(SysAttachmentService.class);
        // 和真实服务一样，每次更新取得新的 Wrapper，避免连续保存累积上次的 SQL 条件。
        when(attachments.lambdaUpdate()).thenAnswer(call -> new LambdaUpdateChainWrapper<>(session.getMapper(SysAttachmentMapper.class)));
        var templateService = transactional(new ContractTemplateServiceImpl(session.getMapper(CtTemplateMapper.class),
                session.getMapper(CtTemplateVersionMapper.class), contracts, session.getMapper(CtCategoryMapper.class),
                null, json, attachments));
        agent = spy(new ContractTitleAgent(contracts, users, templateService));
        var beans = new StaticListableBeanFactory();
        diagnosis = new WorkflowDiagnosisAgentAdapter(beans.getBeanProvider(AgentRuntime.class));
        var templateDraft = new ContractTemplateDraftAgent();
        var reviewAgent = new ContractReviewAgent(json);
        var progressAgent = new WorkflowProgressAgent(workflowInstances);
        catalog = new AgentCatalog(List.of(agent, diagnosis, templateDraft, progressAgent, formAgent, finderAgent,
                formReviewAgent, reviewAgent, creator), configs, json);
        catalog.run(null);
        commands = transactional(new AgentOperationService(operations, runs, todos, skills, json, List.of()));
        inbox = transactional(new AiAgentRunServiceImpl(runs, steps, todos, null, null, null, commands, tenants, null));
        var runner = graph(configs, steps);
        runtime = new AgentRuntimeImpl(configs, runner, tenants, json, catalog, commands, overlay);
        beans.addBean("runtime", runtime);
        controller = new ContractContractController(null, agent, runtime, () -> businessEnabled);
        clauseSearch = new ContractReferenceClauses(session.getMapper(CtTemplateMapper.class),
                session.getMapper(CtTemplateVersionMapper.class), tenants);
        var longDraft = new ContractLongDraftService(runtime, templateDraft, clauseSearch,
                work -> Thread.ofVirtual().name("contract-draft-test").start(work));
        var contractTask = new ContractDraftTaskDefinition(longDraft, templateService);
        beans.addBean("workflowAgent", diagnosis);
        var workflowDiagnosis = new WfProcessDiagnosisServiceImpl(workflowInstances, callbackRecords,
                mock(WfBusinessCallbackMapper.class), tenants, beans.getBeanProvider(InstanceDiagnosisAgent.class));
        workflowController = new WfProcessInstanceController(workflowInstances, null, null, null, workflowDiagnosis,
                progressAgent, beans.getBeanProvider(AgentRuntime.class), () -> businessEnabled);
        var workflowTask = new WorkflowBatchDiagnosisTask(workflowInstances, workflowDiagnosis, tenants);
        var reviewSource = new ContractReviewSource(contracts, session.getMapper(CtTemplateMapper.class), templateService,
                session.getMapper(CtCategoryMapper.class), tenants);
        var reviewTask = new ContractReviewTaskDefinition(reviewSource, reviewAgent, runtime);
        tasks = transactional(new AgentTaskService(session.getMapper(AiAgentTaskMapper.class), List.of(contractTask, workflowTask, reviewTask),
                new AgentTaskActor(users, workerAuth, tenants), tenants, json, pendingDraftWork::add, mock(CostAdmission.class), () -> businessEnabled));
        reviewController = new ContractReviewController(reviewTask, tasks, new ContractReviewReportPdf(new OpenHtmlToPdfClient()), () -> businessEnabled);
        sharedTasks = new AiAgentTaskController(tasks);
        workflowBatches = new WfBatchDiagnosisController(workflowTask, tasks, () -> businessEnabled);
        var draftTasks = new ContractDraftTaskService(tasks, contractTask);
        templates = new ContractTemplateController(templateService, templateDraft, runtime, longDraft, draftTasks, clauseSearch, () -> businessEnabled);
        when(workerAuth.loadFresh(requester)).thenReturn(CachedUserAuth.builder().userId(REQUESTER).tenantId(TENANT)
                .username("测试用户").accountType(1).permissionCodes(List.of("contract:template:create", "contract:template:version",
                        "workflow:instance:query", "workflow:callback:query", "contract:contract:list", "contract:contract:review")).build());
        jdbc.update("INSERT INTO ct_category (id, category_name, category_code, tenant_id) VALUES (?, ?, ?, ?)",
                CATEGORY, "采购合同", "CG", TENANT);
        when(users.getById(REQUESTER)).thenReturn(requester);
        when(users.getById(OWNER)).thenReturn(user(OWNER));
        when(users.getUserPermissionCodes(requester)).thenReturn(List.of("contract:contract:update"));
        var draft = new CtContract();
        draft.setTitle("原合同");
        draft.setCreateBy(OWNER);
        draft.setTemplateId(1L);
        draft.setTemplateVersionId(1L);
        contracts.insert(draft);
        contractId = draft.getId();
    }

    private AgentGraphRunner graph(AiAgentConfigMapper configs, AiAgentRunStepMapper steps) {
        var props = new AgentProperties();
        var parser = new DecisionJsonParser(json);
        var multimodal = new MultimodalSupport(llm, parser, props, new LocalCaches(), mock(AiMetrics.class));
        var module = new AiModuleConfig();
        var graph = new ConversationalAssistantGraph(llm, json, parser, multimodal, mock(TableSchemaInspector.class),
                mock(TableColumnSchemaCache.class), new PromptBudgeter(props), nativeTools,
                Runnable::run, Runnable::run, new ToolParallelExecutor(Runnable::run, Runnable::run, json), module);
        var models = mock(AiModelConfigMapper.class);
        decisionModel = new AiModelConfig();
        var model = decisionModel;
        model.setId(9L);
        model.setStatus(1);
        model.setModelType("text");
        model.setModelName("验收模型");
        model.setProvider("glm");
        model.setModelCode("GLM-4.7-FlashX");
        model.setThinkingDisabled(0);
        when(models.selectOne(any())).thenReturn(model);
        return new AgentGraphRunner(new AgentGraphRegistry(List.of(graph)), new ToolRegistry(List.of()), props,
                null, configs, runs, steps, todos, null, models, null, null, json, null, new AiModelResolver(models, module),
                new AgentRunLifecycle(runs, todos, tx),
                skills, mock(MemoryRecall.class));
    }

    private <T> T transactional(T target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(tx.getTransactionManager());
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(interceptor);
        @SuppressWarnings("unchecked") T managed = (T) proxy.getProxy();
        return managed;
    }

    private static SysUser user(long id) {
        var user = new SysUser();
        user.setId(id);
        user.setStatus(1);
        user.setTenantId(TENANT);
        return user;
    }

    private void login(long id, long tenant, String... permissions) {
        TenantContextHolder.setTenantId(tenant);
        var user = new UserContext();
        user.setUserId(id);
        user.setTenantId(tenant);
        user.setUsername("测试用户");
        UserContext.set(user);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("account", null, permissions));
    }

    private void loginDraftOwner() {
        login(REQUESTER, TENANT, "contract:template:create", "contract:template:version");
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
        if (jdbc != null) { jdbc.execute("SHUTDOWN"); }
    }

    private ChatResponse response(Map<String, Object> decision) {
        return response(json.writeValueAsString(decision));
    }

    private ChatResponse response(String content) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(content);
        return response;
    }

    @Test
    void procurementReviewResumesTheFailedBatchAndKeepsTheReportPrivateAndVersioned() throws Exception {
        prepareReviewDraft("<p>到货后付款</p>" + "<p>采购物资按清单交付</p>".repeat(34) + "<p>验收后付款</p>");
        var submitted = reviewController.submit(contractId).getData();
        assertEquals(3, submitted.total());
        assertEquals(submitted.id(), reviewController.submit(contractId).getData().id());
        verifyNoInteractions(llm);

        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(invocation -> {
            int step = calls.incrementAndGet();
            String prompt = invocation.<ChatRequest>getArgument(0).getContent();
            return switch (step) {
                case 1 -> response(Map.of("findings", List.of(paymentFinding("AMBIGUITY", List.of(
                        Map.of("paragraph", 1, "quote", "到货后付款"))))));
                case 2, 3 -> response(Map.of("findings", List.of(paymentFinding("AMBIGUITY", List.of(
                        Map.of("paragraph", 36, "quote", "模型编造的原文"))))));
                case 4 -> {
                    assertFalse(prompt.contains("到货后付款"));
                    assertTrue(prompt.contains("验收后付款"));
                    yield response(Map.of("findings", List.of()));
                }
                case 5 -> response(Map.of("findings", List.of(paymentFinding("CONFLICT", List.of(
                        Map.of("paragraph", 1, "quote", "到货后付款"), Map.of("paragraph", 36, "quote", "验收后付款"))))));
                default -> throw new AssertionError("不应再次评审已完成的段落");
            };
        });
        runNextReviewWork();
        var failed = tasks.list(submitted.type(), submitted.scope(), null).getFirst();
        assertEquals("FAILED", failed.status());
        assertEquals(1, failed.completed());
        assertTrue(failed.message().contains("结果校验失败"));

        sharedTasks.retry(submitted.id());
        runNextReviewWork();
        assertEquals(5, calls.get());
        var completed = tasks.list(submitted.type(), submitted.scope(), null).getFirst();
        assertEquals("SUCCEEDED", completed.status());
        assertEquals(3, completed.completed());
        // 原尝试、单步重试及恢复后的所有运行均归入同一任务，成功后仍能去重。
        assertEquals(5, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run WHERE parent_task_id = ?",
                Integer.class, submitted.id()));
        assertEquals(completed, sharedTasks.get(submitted.id(), completed.type()).getData());
        assertThrows(BusinessException.class, () -> sharedTasks.get(submitted.id(), "workflow-batch-diagnosis"));
        var view = reviewController.report(contractId, submitted.id()).getBody().getData();
        assertFalse(view.stale());
        assertEquals("采购", view.report().reviewProfile());
        assertEquals("验收后付款", view.paragraphs().getLast().text());
        assertTrue(view.report().findings().stream().anyMatch(finding -> finding.evidence().size() == 2));
        assertEquals(0L, todos.selectCount(null));
        var pdf = reviewController.downloadPdf(contractId, submitted.id());
        assertEquals("application/pdf", pdf.getHeaders().getContentType().toString());
        assertEquals("attachment", pdf.getHeaders().getContentDisposition().getType());
        assertEquals("合同评审报告-" + submitted.id() + ".pdf", pdf.getHeaders().getContentDisposition().getFilename());
        assertEquals("no-store", pdf.getHeaders().getCacheControl());
        assertTrue(pdf.getBody().length > 0);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> reviewController.downloadPdf(contractId + 1, submitted.id())).getCode());

        login(OWNER, TENANT, "contract:contract:list", "contract:contract:review");
        assertTrue(tasks.list(submitted.type(), submitted.scope(), null).isEmpty());
        assertEquals(404, assertThrows(BusinessException.class, () -> sharedTasks.result(submitted.id())).getCode());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> reviewController.downloadPdf(contractId, submitted.id())).getCode());
        login(REQUESTER, TENANT + 1, "contract:contract:list", "contract:contract:review");
        assertEquals(404, assertThrows(BusinessException.class, () -> reviewController.report(contractId, submitted.id())).getCode());
        assertEquals(404, assertThrows(BusinessException.class,
                () -> reviewController.downloadPdf(contractId, submitted.id())).getCode());
        login(REQUESTER, TENANT, "contract:contract:list", "contract:contract:review");
        jdbc.update("UPDATE ct_contract SET title = '已修改草稿' WHERE id = ?", contractId);
        var stale = reviewController.report(contractId, submitted.id()).getBody().getData();
        assertTrue(stale.stale());
        assertTrue(stale.paragraphs().isEmpty());
        assertEquals(view.report().findings(), stale.report().findings());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void contractReviewRepairsBadEvidenceOrFormatAndPublishesOnlyTheOriginalText(boolean malformed) throws Exception {
        prepareReviewDraft("<p>货物送达后支付价款，未写明验收要求。</p>");
        var submitted = reviewController.submit(contractId).getData();
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) {
                return malformed ? response("{\"findings\":[}") : response(Map.of("findings", List.of(
                        paymentFinding("AMBIGUITY", List.of(Map.of("paragraph", 1, "quote", "验收后七日付款"))))));
            }
            var prompt = call.<ChatRequest>getArgument(0);
            assertTrue(prompt.getContent().contains("货物送达后支付价款，未写明验收要求。"));
            assertTrue(prompt.getMessages().getFirst().getContent().contains("核对每个 paragraph 是否存在"));
            return response(Map.of("findings", List.of(paymentFinding("AMBIGUITY", List.of(Map.of("paragraph", 1, "quote", ""))))));
        });

        runNextReviewWork();
        assertEquals(2, calls.get());
        var task = tasks.list(submitted.type(), submitted.scope(), null).getFirst();
        assertEquals("SUCCEEDED", task.status());
        var report = reviewController.report(contractId, submitted.id()).getBody().getData().report();
        var evidence = report.findings().getFirst().evidence().getFirst();
        assertEquals(1, evidence.paragraph());
        assertEquals("货物送达后支付价款，未写明验收要求。", evidence.quote());
    }

    @Test
    void contractReviewUsesTheConfidentialityChecklistAndAcceptsCustomCategories() throws Exception {
        prepareReviewDraft("<p>双方对合作资料保密。</p>");
        jdbc.update("UPDATE ct_category SET category_code = 'BM', category_name = '保密协议' WHERE id = ?", CATEGORY);
        var submitted = reviewController.submit(contractId).getData();
        var attempts = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(invocation -> {
            String prompt = invocation.<ChatRequest>getArgument(0).getContent();
            assertTrue(prompt.contains(attempts.incrementAndGet() == 1 ? "披露对象" : "合作协议"));
            assertFalse(prompt.contains("付款触发条件"));
            return response(Map.of("findings", List.of()));
        });
        // 在途任务按原授权完成，关停期间可以读历史报告，但不能再次发起评审。
        businessEnabled = false;
        runNextReviewWork();
        assertEquals(503, assertThrows(BusinessException.class, () -> reviewController.submit(contractId)).getCode());
        assertEquals("保密", reviewController.report(contractId, submitted.id()).getBody().getData().report().reviewProfile());
        businessEnabled = true;

        jdbc.update("UPDATE ct_category SET category_code = 'PARTNER', category_name = '合作协议' WHERE id = ?", CATEGORY);
        assertTrue(reviewController.report(contractId, submitted.id()).getBody().getData().stale());
        var general = reviewController.submit(contractId).getData();
        runNextReviewWork();
        assertEquals("通用", reviewController.report(contractId, general.id()).getBody().getData().report().reviewProfile());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void contractReviewUsesLowReasoningAndRetriesTimeoutOnceWithTheSameEvidence(boolean completes) throws Exception {
        prepareReviewDraft("<p>货物送达后支付全部价款。</p>");
        decisionModel.setModelCode("GLM-5.3-Flash");
        var submitted = reviewController.submit(contractId).getData();
        var timeout = new ChatResponse();
        timeout.setSuccess(false);
        timeout.setErrorCode("TIMEOUT");
        var requests = new ArrayList<ChatRequest>();
        var models = new ArrayList<AiModelConfig>();
        var budgets = new ArrayList<Duration>();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            models.add(call.getArgument(1));
            budgets.add(call.getArgument(4));
            if (requests.size() == 1 || !completes) return timeout;
            return response(Map.of("findings", List.of()));
        });

        runNextReviewWork();
        assertEquals(2, requests.size());
        assertTrue(models.stream().allMatch(model -> "low".equals(model.getReasoningEffort())
                && Integer.valueOf(0).equals(model.getThinkingDisabled())));
        assertNull(decisionModel.getReasoningEffort());
        assertTrue(models.getLast().getMaxTokens() < models.getFirst().getMaxTokens());
        assertTrue(budgets.getLast().compareTo(Duration.ofSeconds(35)) <= 0);
        assertEquals(requests.getFirst().getContent(), requests.getLast().getContent());
        assertTrue(requests.getLast().getMessages().getFirst().getContent().contains("各用一句话"));
        var finished = tasks.list(submitted.type(), submitted.scope(), null).getFirst();
        assertEquals(completes ? "SUCCEEDED" : "FAILED", finished.status());
        assertEquals(completes ? 1 : 0, finished.completed());
        if (completes) {
            var view = reviewController.report(contractId, submitted.id()).getBody().getData();
            assertEquals("货物送达后支付全部价款。", view.paragraphs().getFirst().text());
        } else {
            assertTrue(finished.message().contains("模型响应超时"));
            assertNotNull(finished.runId());
        }
    }

    private void prepareReviewDraft(String contentHtml) {
        loginDraftOwner();
        var create = new TemplateDtos.CreateRequest();
        create.setName("合同评审测试模板");
        create.setCategoryId(CATEGORY);
        Long template = templates.create(create).getData();
        var version = new TemplateDtos.VersionSaveRequest();
        version.setContentHtml(contentHtml);
        version.setFieldDefs(List.of());
        Long versionId = templates.saveVersion(template, version).getData();
        jdbc.update("UPDATE ct_contract SET template_id = ?, template_version_id = ? WHERE id = ?", template, versionId, contractId);
        login(REQUESTER, TENANT, "contract:contract:list", "contract:contract:review");
    }

    private void runNextReviewWork() throws Exception {
        tasks.dispatch();
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
        }
    }

    private static Map<String, Object> paymentFinding(String kind, List<Map<String, Object>> evidence) {
        return Map.of("topic", "PAYMENT", "kind", kind, "level", "HIGH", "issue", "付款时间待确认",
                "suggestion", "统一付款触发条件", "evidence", evidence);
    }

    private ContractDtos.TitleProposalResponse propose(String answer) {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(response(answer));
        return controller.proposeTitle(contractId, null).getData();
    }

    private AiAgentTodo pending() {
        var result = propose("{\"title\":\"采购合同\"}");
        assertEquals("WAITING_APPROVAL", result.status());
        var todo = todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId()));
        assertTrue(todo.getContent().contains("原合同"));
        assertTrue(todo.getContent().contains("采购合同"));
        return todo;
    }

    private AgentOperationWorker newWorker() {
        return new AgentOperationWorker(operations, commands, catalog, tx);
    }

    private String title() { return contracts.selectById(contractId).getTitle(); }

    /** 起草工具只向模型提供同租户、同分类且已启用模板的匹配片段。 */
    @Test
    void draftAgentFindsAuthorizedReferenceClausesAndRecordsOnlyTheirSource() {
        seedReference(101, 201, TENANT, CATEGORY, 1, "已启用采购模板", "验收参考样例");
        seedReference(102, 202, TENANT + 1, CATEGORY, 1, "其他租户采购模板", "跨租户验收资料");
        seedReference(103, 203, TENANT, CATEGORY, 0, "草稿采购模板", "草稿验收资料");
        seedReference(104, 204, TENANT, CATEGORY + 1, 1, "其他类别模板", "跨分类验收资料");
        login(REQUESTER, TENANT, "contract:template:list", "contract:template:create", "contract:template:version");
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            ChatRequest request = call.getArgument(0);
            if (calls.incrementAndGet() == 1) {
                assertTrue(request.getContent().contains("contract_reference_clauses"));
                return response(Map.of("action", "tool", "calls", List.of(Map.of(
                        "tool", "contract_reference_clauses", "args", Map.of("topic", "验收")))));
            }
            assertTrue(request.getContent().contains("验收参考样例"));
            assertTrue(request.getContent().contains("已启用采购模板"));
            assertFalse(request.getContent().contains("跨租户验收资料"));
            assertFalse(request.getContent().contains("草稿验收资料"));
            assertFalse(request.getContent().contains("跨分类验收资料"));
            return response(Map.of("action", "final", "answer", """
                    {"name":"采购合同","sections":[{"heading":"交付验收","paragraphs":["交付后由双方验收。"]}],"fields":[]}
                    """));
        });

        var result = templates.draftPreview(new TemplateDtos.AiDraftRequest(CATEGORY, "起草采购合同，补充验收条款")).getData();
        assertEquals("SUCCEEDED", result.status());
        assertEquals(2, calls.get());
        assertTrue(result.draft().contentHtml().contains("交付验收"));
        var audit = jdbc.queryForObject("SELECT step_output FROM ai_agent_run_step WHERE run_id = ? AND tool_name = ?",
                String.class, result.runId(), "contract_reference_clauses");
        assertTrue(audit.contains("101/v1"));
        assertFalse(audit.contains("验收参考样例"));

        var snapshot = clauseSearch.load(CATEGORY, "验收");
        jdbc.update("INSERT INTO ct_template_version (id, template_id, version_no, tenant_id, content_html) VALUES (205,101,2,?,?)",
                TENANT, "<p>新版验收</p>");
        jdbc.update("UPDATE ct_template SET current_version_id=205 WHERE id=101");
        assertEquals(snapshot, clauseSearch.restore(CATEGORY, snapshot));
        loginDraftOwner();
        assertTrue(clauseSearch.load(CATEGORY, "验收").isEmpty());
        assertTrue(clauseSearch.restore(CATEGORY, snapshot).isEmpty());
    }

    private void seedReference(long template, long version, long tenant, long category, int status, String name, String clause) {
        jdbc.update("INSERT INTO ct_template (id, category_id, name, current_version_id, status, tenant_id) VALUES (?,?,?,?,?,?)",
                template, category, name, version, status, tenant);
        jdbc.update("INSERT INTO ct_template_version (id, template_id, tenant_id, content_html) VALUES (?,?,?,?)",
                version, template, tenant, "<h2>交付验收</h2><p>" + clause + "</p>");
    }

    /** 活动实例的 Agent 排查使用时间线工具，页面只展示服务端核验的节点与动作。 */
    @Test
    void ongoingDiagnosisUsesApprovalTimelineAndRejectsFabricatedReferences() {
        login(REQUESTER, TENANT, "workflow:instance:query", "workflow:callback:query");
        UserContext.get().setAccountType(1);
        var instance = new ProcessInstanceResponse();
        instance.setId("42");
        instance.setCurrentActivityName("财务复核");
        when(workflowInstances.getInstanceById("42")).thenReturn(instance);
        var pending = new ApprovalDetailResponse.ApprovalTask();
        pending.setStatus(1);
        pending.setCreateTime(LocalDateTime.now().minusMinutes(31));
        var returned = new ApprovalDetailResponse.ApprovalTask();
        returned.setStatus(2);
        returned.setActionType("return");
        returned.setEndTime(LocalDateTime.now().minusHours(2));
        returned.setComment("只应在审批页显示的内部备注");
        var node = new ApprovalDetailResponse.ApprovalNode();
        node.setActivityName("财务复核");
        node.setTasks(List.of(pending, returned));
        var detail = new ApprovalDetailResponse();
        detail.setNodes(List.of(node));
        when(workflowInstances.getApprovalDetail("42")).thenReturn(detail);
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "APPROVAL_TIMELINE", "args", Map.of()))));
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            ChatRequest request = call.getArgument(0);
            assertFalse(request.getContent().contains("只应在审批页显示的内部备注"));
            assertFalse(request.getContent().contains("TERMINAL_DELIVERIES"));
            int attempt = calls.incrementAndGet();
            if (attempt % 2 == 1) return read;
            return response(Map.of("action", "final", "answer",
                    attempt == 2 ? "{\"focus\":\"APPROVAL_PROGRESS\",\"evidence\":[\"T1\",\"T2\"]}"
                            : "{\"focus\":\"APPROVAL_PROGRESS\",\"evidence\":[\"T99\"]}"));
        });

        var verified = workflowController.diagnose("42").getData();
        assertEquals(InstanceDiagnosisResponse.DiagnosisMode.AGENT, verified.diagnosisMode());
        assertTrue(verified.findings().stream().anyMatch(text -> text.contains("已等待 31 分钟")));
        assertTrue(verified.findings().stream().anyMatch(text -> text.contains("退回")));
        assertTrue(verified.steps().stream().anyMatch(step -> "查询审批时间线".equals(step.title())
                && step.source() == InstanceDiagnosisResponse.DiagnosisMode.AGENT));
        var fallback = workflowController.diagnose("42").getData();
        assertEquals(InstanceDiagnosisResponse.DiagnosisMode.RULE, fallback.diagnosisMode());
        assertEquals(verified.findings(), fallback.findings());
        verifyNoInteractions(callbackRecords);
    }

    @Test
    void previewsTemplateAndPersistsOnlyManuallyEditedDraft() {
        decisionModel.setModelCode("GLM-5.3-Flash");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(response("""
                {"name":"办公用品采购协议","sections":[{"heading":"采购与交付（{{ delivery_place }}）",
                  "paragraphs":["甲方为{{party_a}}。","由{{party_a}}验收。<script>文本</script>"]}],
                  "fields":[{"key":"party_a","label":"甲方名称","type":"TEXT","required":true},
                            {"key":"party_a","label":"重复的甲方","type":"TEXTAREA","required":false},
                            {"key":"unused","label":"未引用字段","type":"TEXT","required":false}]}
                """));
        var result = templates.draftPreview(new TemplateDtos.AiDraftRequest(CATEGORY, "起草办公用品采购协议")).getData();
        assertEquals("SUCCEEDED", result.status());
        assertEquals("SUCCEEDED", runs.selectById(result.runId()).getStatus());
        var selected = ArgumentCaptor.forClass(AiModelConfig.class);
        verify(llm).chatForDecision(any(), selected.capture(), any(), any(), any(Duration.class));
        assertEquals("low", selected.getValue().getReasoningEffort());
        assertNull(decisionModel.getReasoningEffort());
        assertNull(operations.selectById(result.runId()));
        assertEquals(0L, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ct_template", Long.class));
        var preview = result.draft();
        assertEquals("办公用品采购协议", preview.name());
        assertTrue(preview.contentHtml().contains("&lt;script&gt;文本&lt;/script&gt;"));
        assertEquals(2, preview.contentHtml().split("data-field=\"party_a\"", -1).length - 1);
        assertTrue(preview.contentHtml().contains("<h2>采购与交付（<span data-field=\"delivery_place\""));
        assertEquals(List.of("delivery_place", "party_a"), preview.fieldDefs().stream().map(field -> field.getKey()).toList());
        var generated = preview.fieldDefs().getFirst();
        assertEquals("delivery_place", generated.getLabel());
        assertEquals("text", generated.getType());
        assertEquals(Boolean.TRUE, generated.getRequired());
        assertEquals("甲方名称", preview.fieldDefs().getLast().getLabel());
        assertTrue(preview.contentHtml().endsWith("</tbody></table>"));
        assertEquals(2, preview.contentHtml().split("盖章处：", -1).length - 1);

        var template = new TemplateDtos.CreateRequest();
        template.setName("确认后的采购协议");
        template.setCategoryId(CATEGORY);
        template.setPaperOrientation("LANDSCAPE");
        template.setMarginPreset("NARROW");
        var version = new TemplateDtos.VersionSaveRequest();
        version.setContentHtml(preview.contentHtml().replace("验收", "复核验收"));
        var save = new TemplateDtos.CreateWithVersionRequest(template, version);
        assertThrows(BusinessException.class, () -> templates.createWithVersion(save));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ct_template", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ct_template_version", Long.class));

        version.setFieldDefs(preview.fieldDefs());
        var id = templates.createWithVersion(save).getData();
        var saved = templates.getInfo(id).getData();
        assertEquals(CtTemplate.STATUS_DRAFT, saved.getStatus());
        assertEquals("确认后的采购协议", saved.getName());
        assertEquals("LANDSCAPE", saved.getPaperOrientation());
        assertEquals("NARROW", saved.getMarginPreset());
        assertEquals(1, saved.getCurrentVersionNo());
        var first = templates.getVersion(saved.getCurrentVersionId()).getData();
        assertTrue(first.getContentHtml().contains("复核验收"));
        assertEquals(2, first.getContentHtml().split("签署日期：", -1).length - 1);
        assertEquals(preview.fieldDefs(), first.getFieldDefs());
    }

    @Test
    void templateDraftRejectsCrossTenantCategoryAndMalformedPlaceholder() {
        login(REQUESTER, TENANT + 1);
        var request = new TemplateDtos.AiDraftRequest(CATEGORY, "起草采购协议");
        assertEquals(404, assertThrows(BusinessException.class, () -> templates.draftPreview(request)).getCode());
        verifyNoInteractions(llm);
        login(REQUESTER, TENANT);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(response("""
                {"name":"采购协议","sections":[{"heading":"采购","paragraphs":["金额为{{total-amount}}。"]}],"fields":[]}
                """));
        var result = templates.draftPreview(request).getData();
        assertEquals("INVALID_OUTPUT", result.status());
        assertEquals("条款正文包含无法识别的变量占位符", runs.selectById(result.runId()).getErrorMsg());
        assertNull(result.draft());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ct_template", Long.class));
    }

    /** 编辑器起草使用已有模板的分类，用户保存前保留原版本。 */
    @Test
    void editorDraftUsesExistingTemplateAndOnlyChangesVersionWhenSaved() {
        var template = new TemplateDtos.CreateRequest();
        template.setName("会议室桌椅采购模板");
        template.setCategoryId(CATEGORY);
        var id = templates.create(template).getData();
        var original = new TemplateDtos.VersionSaveRequest();
        original.setContentHtml("<h1>已有模板正文</h1>");
        original.setFieldDefs(List.of());
        var originalId = templates.saveVersion(id, original).getData();
        var request = new TemplateDtos.AiEditorDraftRequest("补充交付地点");

        login(REQUESTER, TENANT + 1, "contract:template:version");
        assertEquals(404, assertThrows(BusinessException.class, () -> templates.editorDraftPreview(id, request)).getCode());
        verifyNoInteractions(llm);

        login(REQUESTER, TENANT, "contract:template:version");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(response("""
                {"name":"会议室桌椅采购合同","sections":[{"heading":"交付","paragraphs":["交付地点为{{delivery_place}}。"]}],
                 "fields":[{"key":"delivery_place","label":"交付地点","type":"TEXT","required":true}]}
                """));
        var result = templates.editorDraftPreview(id, request).getData();
        assertEquals("SUCCEEDED", result.status());
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm).chatForDecision(prompt.capture(), any(), any(), any(), any(Duration.class));
        assertTrue(prompt.getValue().getContent().contains("合同分类：采购合同"));
        assertTrue(prompt.getValue().getContent().contains("当前模板名称：会议室桌椅采购模板"));
        assertTrue(prompt.getValue().getContent().contains("补充交付地点"));
        assertFalse(prompt.getValue().getContent().contains("已有模板正文"));
        assertEquals(originalId, templates.getInfo(id).getData().getCurrentVersionId());
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ct_template_version", Long.class));

        var version = new TemplateDtos.VersionSaveRequest();
        version.setContentHtml(result.draft().contentHtml());
        version.setFieldDefs(result.draft().fieldDefs());
        var newId = templates.saveVersion(id, version).getData();
        assertEquals(newId, templates.getInfo(id).getData().getCurrentVersionId());
        assertEquals(2, templates.getVersion(newId).getData().getVersionNo());
        assertTrue(templates.getVersion(originalId).getData().getContentHtml().contains("已有模板正文"));
    }

    /** 通过实际 SSE 入口验证多轮模型编排、顺序合并、租户上下文和人工版本保存。 */
    @Test
    void longEditorDraftStreamsProgressAndMergesAllChaptersWithSharedVariables() throws Exception {
        var template = new TemplateDtos.CreateRequest();
        template.setName("通用采购模板");
        template.setCategoryId(CATEGORY);
        long id = templates.create(template).getData();
        var calls = new AtomicInteger();
        var titles = List.of("标的", "交付", "价款", "违约责任");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            ChatRequest input = call.getArgument(0);
            assertTrue(input.isJsonObjectOutput());
            String prompt = input.getContent();
            int index = calls.getAndIncrement();
            if (index == 0) {
                assertTrue(prompt.contains("本轮规划章数：4"));
                assertTrue(input.getMessages().getFirst().getContent().contains("只规划目录"));
                assertEquals(1800, call.<AiModelConfig>getArgument(1).getMaxTokens());
                return response(Map.of("$schema", "https://json-schema.org/draft/2020-12/schema", "name", "物资采购合同", "fields", List.of(
                        Map.of("key", "price", "label", "合同总价", "type", "NUMBER", "required", true)),
                        "sections", titles.stream().map(title -> Map.of("heading", title,
                                "paragraphs", List.of("规划" + title, "核对本章范围"))).toList()));
            }
            int chapter = index < 3 ? index : index - 1;
            assertEquals(3600, call.<AiModelConfig>getArgument(1).getMaxTokens());
            assertTrue(prompt.contains("本轮只写第 " + chapter + " 章正文"));
            assertTrue(prompt.contains("规划交付；核对本章范围"));
            assertTrue(prompt.contains("price 合同总价 NUMBER 必填"));
            if (chapter > 1) assertTrue(prompt.contains("place 交付地点 TEXT 必填"));
            if (index == 2) return response("不是合法的 JSON");
            if (index == 3) assertTrue(prompt.contains("本轮是重试"));
            var sections = new ArrayList<Map<String, Object>>();
            for (int i = 1; i <= 4; i++) {
                sections.add(Map.of("heading", "条款 " + chapter + "." + i,
                        "paragraphs", List.of("按照双方约定履行，金额 {{price}}，交付至 {{place}}。")));
            }
            return response(Map.of("name", "物资采购合同", "sections", sections, "fields", List.of(
                    Map.of("key", "price", "label", "其他名称", "type", "TEXT", "required", false),
                    Map.of("key", "place", "label", "交付地点", "type", "TEXT", "required", true))));
        });

        var mvc = MockMvcBuilders.standaloneSetup(templates).build();
        var stream = mvc.perform(post("/contract/template/{id}/long-draft/stream", id)
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                        .content("""
                                {"requirements":"起草分章的办公物资采购合同","chapterCount":4}
                                """))
                .andExpect(request().asyncStarted()).andReturn();
        stream.getAsyncResult(10_000);
        String body = mvc.perform(asyncDispatch(stream)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var data = body.lines().filter(line -> line.startsWith("data:")).map(line -> line.substring(5).strip()).toList();
        assertEquals("[DONE]", data.getLast());
        var events = data.subList(0, data.size() - 1).stream().map(json::readTree).toList();
        assertEquals(List.of("OUTLINE", "CHAPTER", "CHAPTER", "CHAPTER", "CHAPTER", "CHAPTER", "MERGE", "SUCCEEDED"),
                events.stream().map(event -> event.path("stage").asString()).toList());
        assertEquals(6, calls.get());
        assertTrue(events.get(3).path("message").asString().contains("重新生成"));
        var draft = json.treeToValue(events.getLast().path("draft"), TemplateDtos.DraftPreview.class);
        var html = Jsoup.parseBodyFragment(draft.contentHtml());
        assertEquals(List.of("第 1 章 标的", "第 2 章 交付", "第 3 章 价款", "第 4 章 违约责任", "合同签署"),
                html.select("h2").eachText());
        assertEquals(16, html.select("h3").size());
        assertEquals(16, html.select("[data-field=price]").size());
        assertEquals(1, html.select("table").size());
        assertEquals("合同总价", draft.fieldDefs().getFirst().getLabel());
        assertEquals("number", draft.fieldDefs().getFirst().getType());
        assertNull(templates.getInfo(id).getData().getCurrentVersionId());

        var version = new TemplateDtos.VersionSaveRequest();
        version.setContentHtml(draft.contentHtml());
        version.setFieldDefs(draft.fieldDefs());
        var saved = templates.saveVersion(id, version).getData();
        assertEquals(saved, templates.getInfo(id).getData().getCurrentVersionId());
        assertTrue(templates.getVersion(saved).getData().getContentHtml().contains("第 4 章 违约责任"));
    }

    /** 后台任务独立于提交请求。接手过期租约时保留已验收章节，结果仅供发起人读取和手动保存。 */
    @Test
    void draftTaskRecoversSavedChaptersAndOnlyOwnerCanPreview() throws Exception {
        var template = new TemplateDtos.CreateRequest();
        template.setName("后台起草采购模板");
        template.setCategoryId(CATEGORY);
        Long templateId = templates.create(template).getData();
        var request = new TemplateDtos.AiEditorLongDraftRequest("起草分章采购模板", 4);
        var submitted = templates.submitEditorLongDraft(templateId, request).getData();
        assertEquals("QUEUED", submitted.status());
        assertEquals(submitted.id(), templates.submitEditorLongDraft(templateId, request).getData().id());
        assertEquals(409, assertThrows(BusinessException.class, () -> templates.submitEditorLongDraft(templateId,
                new TemplateDtos.AiEditorLongDraftRequest("改为采购办公设备并补充质保条款", 5))).getCode());
        assertEquals(List.of(submitted.id()), templates.listEditorLongDraftTasks(templateId).getData().stream()
                .map(TemplateDtos.AiDraftTaskResponse::id).toList());
        assertEquals(409, assertThrows(BusinessException.class, () -> templates.previewLongDraftTask(submitted.id())).getCode());
        verifyNoInteractions(llm);

        var sharedPrice = new ContractTemplateDraftAgent.Variable("price", "采购金额", ContractTemplateDraftAgent.VariableType.NUMBER, true);
        var outline = new ContractTemplateDraftAgent.Draft("物资采购合同", List.of("标的", "交付", "结算", "违约责任").stream()
                .map(title -> new ContractTemplateDraftAgent.Section(title, List.of("规划" + title))).toList(), List.of(sharedPrice));
        // 恢复旧检查点时也应省略同名子标题，同时完整保留段落和真正的子条款。
        var firstChapter = new ContractTemplateDraftAgent.Draft("物资采购合同", List.of(
                new ContractTemplateDraftAgent.Section("一、标的", List.of("采购金额为 {{price}}。")),
                new ContractTemplateDraftAgent.Section("标的规格", List.of("规格以订单为准。"))), List.of());
        var checkpoint = new ContractLongDraftService.Checkpoint(outline, List.of(firstChapter));
        jdbc.update("""
                UPDATE ai_agent_task SET status = 'RUNNING', completed_count = 1, checkpoint_json = ?,
                    lease_token = 'expired-lease', lease_expire_time = TIMESTAMPADD(SECOND, -1, CURRENT_TIMESTAMP) WHERE id = ?
                """, json.writeValueAsString(checkpoint), submitted.id());
        assertEquals(1, templates.listEditorLongDraftTasks(templateId).getData().getFirst().completedChapters());

        var calls = new AtomicInteger();
        var repeatedHeadings = List.of("第２章　交付", "（三）结算", "违约责任");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            int chapter = calls.incrementAndGet() + 1;
            ChatRequest modelRequest = call.getArgument(0);
            assertTrue(modelRequest.getContent().contains("本轮只写第 " + chapter + " 章正文"));
            assertTrue(modelRequest.getContent().contains("price 采购金额 NUMBER 必填"));
            return response(Map.of("name", "物资采购合同", "fields", List.of(), "sections", List.of(
                    Map.of("heading", repeatedHeadings.get(chapter - 2), "paragraphs", List.of("按照 {{price}} 履行。")))));
        });
        // 两次调度可能拿到同一定位符。只有一个执行者能领取过期任务。
        tasks.dispatch();
        tasks.dispatch();
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
        }
        assertEquals(3, calls.get());
        var finished = templates.listEditorLongDraftTasks(templateId).getData().getFirst();
        assertEquals("SUCCEEDED", finished.status());
        assertEquals(4, finished.completedChapters());
        assertNull(templates.getInfo(templateId).getData().getCurrentVersionId());
        var preview = templates.previewLongDraftTask(submitted.id()).getBody().getData();
        var html = Jsoup.parseBodyFragment(preview.contentHtml());
        assertEquals(List.of("第 1 章 标的", "第 2 章 交付", "第 3 章 结算", "第 4 章 违约责任", "合同签署"),
                html.select("h2").eachText());
        assertEquals(List.of("标的规格"), html.select("h3").eachText());
        assertTrue(html.text().contains("采购金额为 采购金额。"));
        assertTrue(html.text().contains("规格以订单为准。"));
        assertEquals(4, html.select("[data-field=price]").size());
        assertEquals(1, preview.fieldDefs().size());

        login(OWNER, TENANT, "contract:template:version");
        assertTrue(templates.listEditorLongDraftTasks(templateId).getData().isEmpty());
        assertEquals(404, assertThrows(BusinessException.class, () -> templates.previewLongDraftTask(submitted.id())).getCode());
        login(REQUESTER, TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> templates.previewLongDraftTask(submitted.id())).getCode());
        loginDraftOwner();
        assertFalse(submitted.id().equals(templates.submitEditorLongDraft(templateId, request).getData().id()));
    }

    @Test
    void heartbeatKeepsAnActiveModelCallLeasedAndLostLeaseDoesNotReplayIt() throws Exception {
        loginDraftOwner();
        var submitted = templates.submitLongDraft(new TemplateDtos.AiLongDraftRequest(CATEGORY, "起草采购合同", 4)).getData();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return response(Map.of("name", "采购合同", "fields", List.of(), "sections", List.of("标的", "交付", "价款", "违约").stream()
                    .map(title -> Map.of("heading", title, "paragraphs", List.of("规划" + title))).toList()));
        });
        tasks.dispatch();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempt = executor.submit(pendingDraftWork.remove());
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                jdbc.update("UPDATE ai_agent_task SET lease_expire_time = TIMESTAMPADD(SECOND, 5, CURRENT_TIMESTAMP) WHERE id = ?",
                        submitted.id());
                tasks.heartbeat();
                assertEquals(1L, jdbc.queryForObject("""
                        SELECT COUNT(*) FROM ai_agent_task WHERE id = ? AND step_in_flight = 1
                          AND heartbeat_time IS NOT NULL AND lease_expire_time > TIMESTAMPADD(SECOND, 45, CURRENT_TIMESTAMP)
                        """, Long.class, submitted.id()));
                tasks.dispatch();
                assertTrue(pendingDraftWork.isEmpty());

                jdbc.update("UPDATE ai_agent_task SET lease_expire_time = TIMESTAMPADD(SECOND, -1, CURRENT_TIMESTAMP) WHERE id = ?",
                        submitted.id());
                tasks.dispatch();
                executor.submit(pendingDraftWork.remove()).get(5, TimeUnit.SECONDS);
                var failed = templates.listLongDraftTasks(CATEGORY).getData().getFirst();
                assertEquals("FAILED", failed.status());
                assertEquals(0, failed.completedChapters());
                assertTrue(failed.message().contains("无法确认"));
            } finally {
                release.countDown();
            }
            attempt.get(10, TimeUnit.SECONDS);
        }
        verify(llm).chatForDecision(any(), any(), any(), any(), any(Duration.class));
        assertEquals("FAILED", templates.listLongDraftTasks(CATEGORY).getData().getFirst().status());
    }

    /** 真实模型调用被阻塞期间由本人取消。迟到结果不得恢复租约、保存新章节或覆盖取消终态。 */
    @Test
    void cancelChecksOwnerAndScopeAndFencesInFlightResult() throws Exception {
        loginDraftOwner();
        var request = new TemplateDtos.AiLongDraftRequest(CATEGORY, "取消测试", 4);
        var id = templates.submitLongDraft(request).getData().id();
        login(OWNER, TENANT, "contract:template:create", "contract:template:version");
        assertEquals(404, assertThrows(BusinessException.class, () -> sharedTasks.cancel(id)).getCode());
        login(REQUESTER, TENANT);
        assertEquals(403, assertThrows(BusinessException.class, () -> sharedTasks.cancel(id)).getCode());
        loginDraftOwner();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return response(Map.of("name", "采购合同", "fields", List.of(), "sections", List.of("标的", "交付", "价款", "违约").stream()
                    .map(title -> Map.of("heading", title, "paragraphs", List.of("规划" + title))).toList()));
        });
        tasks.dispatch();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempt = executor.submit(pendingDraftWork.remove());
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertNotNull(jdbc.queryForObject("SELECT current_step FROM ai_agent_run WHERE parent_task_id=?", String.class, id));
                assertEquals("CANCELLED", sharedTasks.cancel(id).getData().status());
                assertEquals("CANCELLED", sharedTasks.cancel(id).getData().status());
            } finally {
                release.countDown();
            }
            attempt.get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, jdbc.queryForObject("""
                SELECT COUNT(*) FROM ai_agent_task WHERE id=? AND status='CANCELLED'
                  AND lease_token IS NULL AND active_key IS NULL AND result_json IS NULL AND completed_count=0
                """, Integer.class, id));
        assertThrows(BusinessException.class, () -> sharedTasks.retry(id));
        var next = templates.submitLongDraft(request).getData().id();
        assertNotEquals(id, next);
        assertEquals("CANCELLED", sharedTasks.cancel(next).getData().status());
        tasks.dispatch();
        assertTrue(pendingDraftWork.isEmpty());
    }

    /** 即使租约有效，独立超时补扫也能停止卡住的章节，并围栏迟到结果。 */
    @Test
    void chapterDeadlineEndsTheAttemptAndRetainsTheCheckpointForRetry() throws Exception {
        loginDraftOwner();
        var submitted = templates.submitLongDraft(new TemplateDtos.AiLongDraftRequest(CATEGORY, "起草采购合同", 4)).getData();
        var outline = new ContractTemplateDraftAgent.Draft("采购合同", List.of("标的", "交付", "价款", "违约").stream()
                .map(title -> new ContractTemplateDraftAgent.Section(title, List.of("规划" + title))).toList(), List.of());
        var firstChapter = new ContractTemplateDraftAgent.Draft("采购合同",
                List.of(new ContractTemplateDraftAgent.Section("标的", List.of("保留原章节。"))), List.of());
        var checkpoint = new ContractLongDraftService.Checkpoint(outline, List.of(firstChapter));
        var saved = json.writeValueAsString(checkpoint);
        jdbc.update("UPDATE ai_agent_task SET completed_count = 1, checkpoint_json = ? WHERE id = ?", saved, submitted.id());
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
            return response(Map.of("name", "采购合同", "fields", List.of(), "sections",
                    List.of(Map.of("heading", "交付", "paragraphs", List.of("迟到的交付条款。")))));
        });

        tasks.dispatch();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempt = executor.submit(pendingDraftWork.remove());
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                jdbc.update("UPDATE ai_agent_task SET step_deadline_time = TIMESTAMPADD(SECOND, -1, CURRENT_TIMESTAMP) WHERE id = ?",
                        submitted.id());
                tasks.heartbeat();
                var failed = templates.listLongDraftTasks(CATEGORY).getData().getFirst();
                assertEquals("FAILED", failed.status());
                assertEquals(1, failed.completedChapters());
                assertTrue(failed.message().contains("超时"));
                tasks.dispatch();
                assertTrue(pendingDraftWork.isEmpty());
            } finally {
                release.countDown();
            }
            attempt.get(10, TimeUnit.SECONDS);
        }
        assertEquals(saved, jdbc.queryForObject("SELECT checkpoint_json FROM ai_agent_task WHERE id = ?", String.class, submitted.id()));
        var retry = tasks.retry(submitted.id(), null, null);
        assertEquals("QUEUED", retry.status());
        assertEquals(1, retry.completed());
        assertNull(jdbc.queryForObject("SELECT deadline_time FROM ai_agent_task WHERE id = ?", Timestamp.class, submitted.id()));
    }

    @Test
    void retentionDropsExpiredEventsAndCancelledTasksOnly() {
        var id = templates.submitLongDraft(new TemplateDtos.AiLongDraftRequest(CATEGORY, "采购合同", 4)).getData().id();
        sharedTasks.cancel(id);
        var cutoff = LocalDateTime.now().minusDays(30);
        jdbc.update("UPDATE ai_agent_task SET update_time = ? WHERE id = ?", cutoff.minusDays(1), id);
        jdbc.update("""
                INSERT INTO ai_task_event(tenant_id,source_type,source_id,event_kind,event_time)
                VALUES (?,'TASK',?,'SUBMIT',?), (?,'TASK',?,'STATE',CURRENT_TIMESTAMP)
                """, TENANT, id, cutoff.minusDays(1), TENANT, id);
        assertEquals(1, cleanup.deleteTaskEventByIds(cleanup.selectExpiredTaskEventIds(cutoff)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_task_event", Integer.class));
        assertEquals(1, cleanup.deleteExpiredTaskByIds(cleanup.selectExpiredTaskIds(cutoff), cutoff));
    }

    /** 清理和用户重试并发时，已返回队列的任务仍保留原检查点。 */
    @Test
    void retentionRechecksWhetherATerminalTaskWasRetried() {
        var submitted = templates.submitLongDraft(new TemplateDtos.AiLongDraftRequest(CATEGORY, "起草采购合同", 4)).getData();
        jdbc.update("""
                UPDATE ai_agent_task SET status = 'FAILED', active_key = NULL, update_time = TIMESTAMPADD(DAY, -31, CURRENT_TIMESTAMP)
                WHERE id = ?
                """, submitted.id());
        var cutoff = LocalDateTime.now().minusDays(30);
        var selected = cleanup.selectExpiredTaskIds(cutoff);
        assertEquals(List.of(submitted.id()), selected);
        assertEquals("QUEUED", tasks.retry(submitted.id(), null, null).status());
        assertEquals(0, cleanup.deleteExpiredTaskByIds(selected, cutoff));
        jdbc.update("UPDATE ai_agent_task SET status = 'FAILED', update_time = ? WHERE id = ?",
                cutoff.minusDays(1), submitted.id());
        assertEquals(1, cleanup.deleteExpiredTaskByIds(selected, cutoff));
    }

    /** 使用真实注册和运行流程，验证仅回传受限内容，格式错误与业务拒绝均不产生建议值。 */
    @Test
    void skillCreatorOnlyReturnsValidatedDraftFields() {
        var goal = new SkillDtos.Generate("整理每周积压趋势");
        var draft = Map.<String, Object>of("code", "weekly-backlog", "name", " 每周积压 ",
                "description", "周报", "instructions", List.of("核对各周待办。", "标记增幅超过 2.5% 的事项。"));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(
                response(draft),
                response(Map.of("code", "work-summary", "name", "任务汇总", "description", "周报",
                        "instructions", "1. 收集任务。 2. 按状态分类。3. 逐项概括。\r\n4、核实进度。")),
                response(Map.of("code", "long", "name", "超长", "description", "周报", "instructions", List.of("查".repeat(798)))),
                response(Map.of("code", "action-list", "name", "保留", "description", "概要", "instructions", "检查")),
                response(Map.of("code", "bad-link", "name", "链接", "description", "概要", "instructions", "https://example.org")),
                response(Map.of("code", "extra", "name", "越权", "description", "概要", "instructions", "检查", "revision", 1)));

        // 仅首个请求命中试点。真实图必须使用归属核验时解析的决策模型，回调本身不能进入审计正文。
        when(overlay.applyTo(any())).thenReturn((model, binding) -> model != null ? 81L : null).thenReturn(null);
        var result = runtime.runOn(creator, "platform", () -> goal);
        assertEquals("SUCCEEDED", result.status().name());
        var content = result.value().content();
        assertEquals("每周积压", content.name());
        assertEquals("1. 核对各周待办。\n2. 标记增幅超过 2.5% 的事项。", content.instructions());
        assertTrue(result.observations().isEmpty());
        var run = runs.selectById(result.runId());
        assertEquals(81L, run.getPilotBatchId());
        assertFalse(json.writeValueAsString(run).contains("pilotBatchId"));
        assertFalse(run.getExecutionProfile().contains("observation"));
        assertEquals("技能创建助手", run.getInputSummary());
        assertFalse(run.getExecutionProfile().contains(goal.goal()));
        assertFalse(run.getFinalAnswer().contains("核对各周待办"));
        var inline = runtime.runOn(creator, "platform", () -> goal);
        assertNull(runs.selectById(inline.runId()).getPilotBatchId());
        assertEquals("1. 收集任务。\n2. 按状态分类。\n3. 逐项概括。\n4. 核实进度。", inline.value().content().instructions());
        for (String reason : List.of("BUSINESS_REJECTED", "BUSINESS_REJECTED", "BUSINESS_REJECTED", "INVALID_FORMAT")) {
            var invalid = runtime.runOn(creator, "platform", () -> goal);
            assertEquals("INVALID_OUTPUT", invalid.status().name());
            assertEquals(reason, invalid.failureCode().name());
            assertNull(invalid.value());
        }
    }

    /** 通过正式图检查模型调用线程仍能复核本人权限，拒绝模型伪造的编号，历史不留业务输入。 */
    @Test
    void processFinderValidatesSlotsWithoutSavingQueriesOrCreatingTodos() {
        login(REQUESTER, TENANT, "workflow:instance:start", "workflow:process:query", "workflow:process:list", "workflow:form:query");
        var checks = new AtomicInteger();
        var facts = new WorkflowProcessFinderAgent.Facts("培训缺白板笔", List.of("办公用品领用", "差旅报销"), () -> {
            assertEquals(REQUESTER, UserContext.getCurrentUserId());
            assertEquals(TENANT, TenantContextHolder.getTenantId());
            assertTrue(WorkflowPermissionSupport.hasAuthority("workflow:form:query"));
            checks.incrementAndGet();
        });
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(
                response(Map.of("slots", List.of(1))), response(Map.of("slots", List.of(8801))));
        var outcome = runtime.runOn(finderAgent, String.valueOf(REQUESTER), () -> facts);
        assertEquals("SUCCEEDED", outcome.status().name());
        assertEquals(List.of(1), outcome.value().slots());
        var run = runs.selectById(outcome.runId());
        assertEquals("自然语言找流程", run.getInputSummary());
        assertNull(run.getFinalAnswer());
        var steps = jdbc.queryForList("SELECT step_input,step_output FROM ai_agent_run_step WHERE run_id=?", outcome.runId());
        assertFalse(steps.isEmpty());
        var history = run.getExecutionProfile() + steps;
        assertFalse(history.contains("白板笔") || history.contains("办公用品领用"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_todo WHERE run_id=?", Integer.class, outcome.runId()));
        var rejected = runtime.runOn(finderAgent, String.valueOf(REQUESTER), () -> facts);
        assertEquals("INVALID_OUTPUT", rejected.status().name());
        assertNull(rejected.value());
        assertEquals(2, checks.get());
    }

    /** 真实执行图的请求线程按原审批人复核。AI 历史不复制表单或意见，也不产生新待办。 */
    @Test
    void formReviewUsesApprovedEvidenceWithoutRetainingMaterial() {
        login(REQUESTER, TENANT, "workflow:instance:query", "workflow:task:query", "workflow:task:complete");
        var checks = new AtomicInteger();
        var facts = new WorkflowFormReviewAgent.Facts(List.of(new Material(3, "申请用途", "试制模具", true)), () -> {
            assertEquals(REQUESTER, UserContext.getCurrentUserId());
            assertEquals(TENANT, TenantContextHolder.getTenantId());
            assertTrue(WorkflowPermissionSupport.hasAuthority("workflow:task:complete"));
            checks.incrementAndGet();
        });
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(
                response(Map.of("summarySlots", List.of(3), "questions",
                        List.of(Map.of("text", "请说明申请用途对应的试制范围？", "slots", List.of(3))))),
                response(Map.of("summarySlots", List.of(1), "questions", List.of())));
        var outcome = runtime.runOn(formReviewAgent, "42", () -> facts);
        assertEquals("SUCCEEDED", outcome.status().name());
        assertEquals(List.of(3), outcome.value().questions().getFirst().slots());
        var run = runs.selectById(outcome.runId());
        assertEquals("表单智能审核", run.getInputSummary());
        assertNull(run.getFinalAnswer());
        var steps = jdbc.queryForList("SELECT step_input,step_output FROM ai_agent_run_step WHERE run_id=?", outcome.runId());
        assertFalse(steps.isEmpty());
        String history = run.getExecutionProfile() + steps;
        assertFalse(history.contains("试制") || history.contains("申请用途"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_todo WHERE run_id=?", Integer.class, outcome.runId()));
        assertEquals("INVALID_OUTPUT", runtime.runOn(formReviewAgent, "42", () -> facts).status().name());
        assertEquals(2, checks.get());
    }

    /** 走正式目录、决策图和严格结果解码。业务文本和提取值不能进入运行、步骤或待办。 */
    @Test
    void formExtractionIsReadOnlyAndStoresNoApplicationText() {
        login(REQUESTER, TENANT, "workflow:instance:start", "workflow:form:query", "workflow:process:query");
        var field = new WorkflowFormFields.Field("equipment", "用品", "text", true, List.of(), 50, null, null, 0);
        var facts = new WorkflowFormAgent.Facts("培训申领金属白板笔", List.of(field));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(
                response(Map.of("picks", List.of(Map.of("slot", 1, "quote", "金属白板笔")))),
                response(Map.of("picks", List.of(Map.of("slot", 1, "quote", "签字笔")))));
        var outcome = runtime.runOn(formAgent, "8611", () -> facts);
        assertEquals("SUCCEEDED", outcome.status().name());
        assertEquals("金属白板笔", outcome.value().picks().getFirst().quote());
        var run = runs.selectById(outcome.runId());
        assertEquals("流程智能填表", run.getInputSummary());
        assertFalse(run.getExecutionProfile().contains("金属白板笔"));
        assertNull(run.getFinalAnswer());
        var steps = jdbc.queryForList("SELECT step_input,step_output FROM ai_agent_run_step WHERE run_id=?", outcome.runId());
        assertFalse(steps.isEmpty());
        assertFalse(steps.toString().contains("金属白板笔"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_todo WHERE run_id=?", Integer.class, outcome.runId()));
        var rejected = runtime.runOn(formAgent, "8611", () -> facts);
        assertEquals("INVALID_OUTPUT", rejected.status().name());
        assertNull(rejected.value());
    }

    @Test
    void workflowProgressPublishesOnlyValidatedResultsAndChecksTheCallerBeforeCallingTheModel() throws Exception {
        login(REQUESTER, TENANT, "workflow:instance:query");
        assertEquals(403, assertThrows(BusinessException.class, () -> workflowController.summarizeProgress("42")).getCode());
        verifyNoInteractions(llm, workflowInstances);
        UserContext.get().setAccountType(1);
        var instance = new ProcessInstanceResponse();
        instance.setId("42");
        instance.setCurrentActivityName("采购复核");
        when(workflowInstances.getInstanceById("42")).thenReturn(instance);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(response(Map.of("stage", "ACTIVE", "text", "流程进行中，当前节点是采购复核。")),
                        response(Map.of("stage", "ENDED", "text", "流程已结束。")));

        var mvc = MockMvcBuilders.standaloneSetup(workflowController).build();
        var http = mvc.perform(post("/workflow/instance/42/progress-summary")).andExpect(status().isOk())
                .andReturn().getResponse();
        var result = json.readTree(http.getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertEquals("SUCCEEDED", result.path("status").asText());
        assertEquals("ACTIVE", result.path("value").path("stage").asText());
        var first = runs.selectById(result.path("runId").asLong());
        var firstProfile = json.readTree(first.getExecutionProfile());
        assertEquals("progress", firstProfile.path("phase").asText());
        assertEquals(15, firstProfile.path("timeoutSeconds").asInt());
        assertEquals(700, firstProfile.path("maxOutputTokens").asInt());
        assertFalse(first.getExecutionProfile().contains("采购复核"));

        var config = configs.selectById(first.getAgentId());
        config.setSystemPrompt("验收管理员提示");
        configs.updateById(config);

        var invalid = workflowController.summarizeProgress("42").getData();
        assertEquals("INVALID_OUTPUT", invalid.status().name());
        assertNull(invalid.value());
        assertTrue(invalid.failureReason().contains("实际状态"));
        assertEquals("BUSINESS_REJECTED", invalid.failureCode().name());
        var second = json.readTree(runs.selectById(invalid.runId()).getExecutionProfile());
        assertEquals(firstProfile.path("requiredPromptVersion"), second.path("requiredPromptVersion"));
        assertFalse(firstProfile.path("adminPromptVersion").equals(second.path("adminPromptVersion")));
    }

    /** 第二章失败后保留第一章及其变量，重试原任务只调用剩余章节。 */
    @Test
    void failedDraftTaskRetriesFromFirstIncompleteChapter() throws Exception {
        var template = new TemplateDtos.CreateRequest();
        template.setName("章节重试采购模板");
        template.setCategoryId(CATEGORY);
        Long templateId = templates.create(template).getData();
        var request = new TemplateDtos.AiEditorLongDraftRequest("起草分章采购模板", 4);
        var submitted = templates.submitEditorLongDraft(templateId, request).getData();
        var calls = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            String prompt = ((ChatRequest) call.getArgument(0)).getContent();
            int step = calls.getAndIncrement();
            if (step == 0) {
                assertTrue(prompt.contains("本轮规划章数：4"));
                return response(Map.of("name", "物资采购合同", "fields", List.of(), "sections",
                        List.of("标的", "交付", "结算", "违约责任").stream().map(title -> Map.of(
                                "heading", title, "paragraphs", List.of("规划" + title))).toList()));
            }
            int chapter = List.of(1, 2, 2, 2, 3, 4).get(step - 1);
            assertTrue(prompt.contains("本轮只写第 " + chapter + " 章正文"));
            if (chapter > 1) assertTrue(prompt.contains("price 采购金额 NUMBER 必填"));
            if (step == 2 || step == 3) return response("不是合法的 JSON");
            return response(Map.of("name", "物资采购合同", "fields", chapter == 1 ? List.of(
                    Map.of("key", "price", "label", "采购金额", "type", "NUMBER", "required", true)) : List.of(),
                    "sections", List.of(Map.of("heading", "第 " + chapter + " 章条款", "paragraphs",
                            List.of(chapter == 1 ? "保留的第一章正文，金额为 {{price}}。" : "按照 {{price}} 履行。")))));
        });

        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            tasks.dispatch();
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
            var failed = templates.listEditorLongDraftTasks(templateId).getData().getFirst();
            assertEquals("FAILED", failed.status());
            assertEquals(1, failed.completedChapters());
            assertNotNull(failed.runId());
            assertEquals(4, calls.get());

            businessEnabled = false;
            assertEquals(503, assertThrows(BusinessException.class, () -> sharedTasks.retry(submitted.id())).getCode());
            assertEquals(503, assertThrows(BusinessException.class, () -> templates.retryEditorLongDraftTask(templateId, submitted.id())).getCode());
            assertEquals(503, assertThrows(BusinessException.class, () -> templates.submitEditorLongDraft(templateId, request)).getCode());
            assertEquals(503, assertThrows(BusinessException.class, () -> templates.editorLongDraftPreview(templateId, request)).getCode());
            assertEquals("FAILED", templates.listEditorLongDraftTasks(templateId).getData().getFirst().status());
            assertEquals(4, calls.get());
            businessEnabled = true;
            assertEquals(404, assertThrows(BusinessException.class, () -> templates.retryLongDraftTask(submitted.id())).getCode());
            login(OWNER, TENANT);
            assertEquals(404, assertThrows(BusinessException.class,
                    () -> templates.retryEditorLongDraftTask(templateId, submitted.id())).getCode());
            login(REQUESTER, TENANT + 1);
            assertEquals(404, assertThrows(BusinessException.class,
                    () -> templates.retryEditorLongDraftTask(templateId, submitted.id())).getCode());
            loginDraftOwner();

            var mvc = MockMvcBuilders.standaloneSetup(sharedTasks).build();
            mvc.perform(post("/ai/agent/task/{id}/retry", submitted.id()))
                    .andExpect(status().isOk());
            var queued = templates.retryEditorLongDraftTask(templateId, submitted.id()).getData();
            assertEquals(submitted.id(), queued.id());
            assertEquals("QUEUED", queued.status());
            assertEquals(1, queued.completedChapters());
            assertTrue(queued.message().contains("已完成 1 项"));
            assertNull(queued.runId());
            assertEquals(4, calls.get());
            assertEquals(submitted.id(), templates.submitEditorLongDraft(templateId, request).getData().id());

            tasks.dispatch();
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
        }
        assertEquals(7, calls.get());
        var completed = templates.listEditorLongDraftTasks(templateId).getData().getFirst();
        assertEquals("SUCCEEDED", completed.status());
        assertEquals(4, completed.completedChapters());
        var preview = templates.previewLongDraftTask(submitted.id()).getBody().getData();
        assertTrue(preview.contentHtml().contains("保留的第一章正文"));
        assertEquals("采购金额", preview.fieldDefs().getFirst().getLabel());
        assertNull(templates.getInfo(templateId).getData().getCurrentVersionId());
        assertEquals(409, assertThrows(BusinessException.class,
                () -> templates.retryEditorLongDraftTask(templateId, submitted.id())).getCode());
    }

    /** 老任务若已丢失检查点则从零排队，同范围存在活跃任务时保持原失败记录。 */
    @Test
    void legacyDraftTaskRestartsOnlyWhenNoOtherDraftIsActive() {
        var request = new TemplateDtos.AiLongDraftRequest(CATEGORY, "起草物资采购合同", 4);
        var oldTask = templates.submitLongDraft(request).getData();
        jdbc.update("UPDATE ai_agent_task SET status = 'FAILED', completed_count = 2, active_key = NULL WHERE id = ?",
                oldTask.id());
        var active = templates.submitLongDraft(request).getData();
        assertEquals(409, assertThrows(BusinessException.class, () -> templates.retryLongDraftTask(oldTask.id())).getCode());
        var failed = templates.listLongDraftTasks(CATEGORY).getData().stream().filter(task -> task.id().equals(oldTask.id()))
                .findFirst().orElseThrow();
        assertEquals("FAILED", failed.status());
        assertEquals(2, failed.completedChapters());

        jdbc.update("UPDATE ai_agent_task SET status = 'FAILED', active_key = NULL WHERE id = ?", active.id());
        var queued = templates.retryLongDraftTask(oldTask.id()).getData();
        assertEquals(oldTask.id(), queued.id());
        assertEquals("QUEUED", queued.status());
        assertEquals(0, queued.completedChapters());
        assertTrue(queued.message().contains("从头重试"));
        verifyNoInteractions(llm);
    }

    /** 工作流用同一队列、检查点和重试接口。真实诊断 Agent 的结果跨重试保留。 */
    @Test
    void workflowBatchUsesSharedTaskApiAndResumesAfterFirstDiagnosis() throws Exception {
        login(REQUESTER, TENANT, "workflow:instance:query", "workflow:callback:query");
        UserContext.get().setAccountType(1);
        var ended = new ProcessInstanceResponse();
        ended.setId("42");
        ended.setInstanceTitle("采购审批");
        ended.setProcessDefinitionKey("purchase");
        ended.setEndTime(LocalDateTime.of(2026, 12, 9, 9, 0));
        var running = new ProcessInstanceResponse();
        running.setId("43");
        running.setInstanceTitle("请假审批");
        when(workflowInstances.getInstanceById("42")).thenReturn(ended);
        when(workflowInstances.getInstanceById("43")).thenReturn(running)
                .thenThrow(new IllegalStateException("模拟第二项失败")).thenReturn(running);
        var delivery = new WfCallbackRecord();
        delivery.setId(56L);
        delivery.setCallbackId(8L);
        delivery.setStatus("FAILED");
        delivery.setHttpStatus(503);
        delivery.setCreateTime(ended.getEndTime().plusSeconds(1));
        when(callbackRecords.selectList(any())).thenReturn(List.of(delivery));
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "TERMINAL_DELIVERIES", "args", Map.of()))));
        var conclusion = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D1\"]}"));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(read, conclusion);

        var submitted = workflowBatches.submit(new WfBatchDiagnosisController.Request(List.of(42L, 43L, 42L))).getData();
        assertEquals(2, submitted.total());
        assertEquals("QUEUED", submitted.status());
        assertEquals(409, assertThrows(BusinessException.class, () -> sharedTasks.result(submitted.id())).getCode());
        verifyNoInteractions(llm);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            tasks.dispatch();
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
            var failed = sharedTasks.list(WorkflowBatchDiagnosisTask.CODE, WorkflowBatchDiagnosisTask.SCOPE, null)
                    .getData().getFirst();
            assertEquals("FAILED", failed.status());
            assertEquals(1, failed.completed());

            login(REQUESTER, TENANT, "contract:template:version");
            assertEquals(403, assertThrows(BusinessException.class, () -> sharedTasks.retry(submitted.id())).getCode());
            login(OWNER, TENANT, "workflow:instance:query", "workflow:callback:query");
            UserContext.get().setAccountType(1);
            assertEquals(404, assertThrows(BusinessException.class, () -> sharedTasks.retry(submitted.id())).getCode());
            login(REQUESTER, TENANT, "workflow:instance:query", "workflow:callback:query");
            UserContext.get().setAccountType(1);

            var mvc = MockMvcBuilders.standaloneSetup(sharedTasks).build();
            mvc.perform(post("/ai/agent/task/{id}/retry", submitted.id())).andExpect(status().isOk());
            var queued = sharedTasks.retry(submitted.id()).getData();
            assertEquals("QUEUED", queued.status());
            assertEquals(1, queued.completed());
            tasks.dispatch();
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
        }

        var report = (WorkflowBatchDiagnosisTask.Report) sharedTasks.result(submitted.id()).getBody().getData();
        assertEquals(List.of("42", "43"), report.items().stream().map(item -> item.instance().id()).toList());
        var verified = report.items().getFirst().diagnosis();
        assertEquals(InstanceDiagnosisResponse.DiagnosisMode.AGENT, verified.diagnosisMode());
        assertEquals(List.of("56"), verified.citedRecordIds());
        assertEquals(InstanceDiagnosisResponse.DiagnosisMode.RULE, report.items().getLast().diagnosis().diagnosisMode());
        verify(llm, times(2)).chatForDecision(any(), any(), any(), any(), any(Duration.class));
        verify(workflowInstances, times(2)).getInstanceById("42");
    }

    /** 已排队的任务在权限撤销后不能调用诊断 Agent。 */
    @Test
    void workflowBatchRechecksPermissionsWhenItStarts() throws Exception {
        login(REQUESTER, TENANT, "workflow:instance:query", "workflow:callback:query");
        UserContext.get().setAccountType(1);
        var instance = new ProcessInstanceResponse();
        instance.setId("42");
        when(workflowInstances.getInstanceById("42")).thenReturn(instance);
        var queued = workflowBatches.submit(new WfBatchDiagnosisController.Request(List.of(42L))).getData();
        when(workerAuth.loadFresh(requester)).thenReturn(CachedUserAuth.builder().userId(REQUESTER).tenantId(TENANT)
                .username("测试用户").accountType(1).permissionCodes(List.of("workflow:instance:query")).build());
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            tasks.dispatch();
            worker.submit(pendingDraftWork.remove()).get(10, TimeUnit.SECONDS);
        }
        var failed = sharedTasks.list(WorkflowBatchDiagnosisTask.CODE, WorkflowBatchDiagnosisTask.SCOPE, null)
                .getData().getFirst();
        assertEquals(queued.id(), failed.id());
        assertEquals("FAILED", failed.status());
        assertEquals(0, failed.completed());
        verify(workflowInstances, times(1)).getInstanceById("42");
        verifyNoInteractions(llm);
    }

    private void approve(AiAgentTodo todo) {
        login(OWNER, TENANT);
        inbox.handleTodo(todo.getId(), true, "同意");
    }

    @Test
    void assistantTodoSummariesExcludeSharedHandledAndOtherOwners() {
        jdbc.update("INSERT INTO ai_agent_todo (run_id, title, content, status, approver_ids, tenant_id) VALUES"
                        + " (1, '我的待办', '内部写操作参数', 'PENDING', ?, ?),"
                        + " (1, '已办', '', 'APPROVED', ?, ?),"
                        + " (1, '通用待办', '', 'PENDING', NULL, ?),"
                        + " (1, '他人待办', '', 'PENDING', ?, ?),"
                        + " (1, '其他租户待办', '', 'PENDING', ?, ?)",
                "[" + OWNER + "]", TENANT, "[" + OWNER + "]", TENANT, TENANT,
                "[" + (OWNER + 1) + "]", TENANT, "[" + OWNER + "]", TENANT + 1);
        login(OWNER, TENANT, "ai:agent:approve");

        var result = inbox.pageMyPendingTodoSummaries(5);
        assertEquals(1, result.getTotal());
        var todo = result.getRecords().getFirst();
        assertEquals("我的待办", todo.getTitle());
        assertNull(todo.getContent());
    }

    @Test
    void onlyAssignedCreatorCanApproveAndConcurrentWorkersApplyOnce() throws Exception {
        var todo = pending();
        login(REQUESTER, TENANT, "ai:agent:approve");
        assertEquals(0L, inbox.pageTodos("PENDING", 1, 10, false).get("total"));
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        login(OWNER, TENANT + 1);
        assertEquals(0L, inbox.pageTodos("PENDING", 1, 10, true).get("total"));
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        login(OWNER, TENANT);
        assertEquals(1L, inbox.pageTodos("PENDING", 1, 10, true).get("total"));
        assertEquals(1L, inbox.pageTodos("PENDING", 1, 10, false, todo.getId()).get("total"));
        assertEquals(0L, inbox.pageTodos("PENDING", 1, 10, false, todo.getId() + 1).get("total"));
        approve(todo);
        assertThrows(BusinessException.class, () -> inbox.handleTodo(todo.getId(), true, ""));
        assertEquals("READY", operations.selectById(todo.getRunId()).getStatus());
        assertNull(runs.selectById(todo.getRunId()).getFinalAnswer());
        assertEquals("原合同", title());
        // 使用两个全新 worker 同时扫描已提交任务，模拟审批进程退出后被两个节点接管。
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> { start.await(); newWorker().recover(); return null; });
            var second = pool.submit(() -> { start.await(); newWorker().recover(); return null; });
            start.countDown();
            first.get();
            second.get();
        }
        newWorker().recover();
        assertEquals("采购合同", title());
        assertEquals("DONE", operations.selectById(todo.getRunId()).getStatus());
        var finished = runs.selectById(todo.getRunId());
        assertEquals("SUCCEEDED", finished.getStatus());
        assertEquals("合同草稿标题已更新并核验", finished.getFinalAnswer());
        var records = (List<?>) inbox.pageTodos("APPROVED", 1, 10, true).get("records");
        assertEquals("SUCCEEDED", ((AiAgentTodo) records.getFirst()).getRunStatus());
        verify(agent, times(1)).execute(eq(todo.getRunId()), any(), any(), eq(OWNER));
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        var model = ArgumentCaptor.forClass(AiModelConfig.class);
        verify(llm).chatForDecision(prompt.capture(), model.capture(), any(), any(), any(Duration.class));
        assertEquals(1, model.getValue().getThinkingDisabled());
        assertTrue(prompt.getValue().getContent().contains("\"原标题\":\"原合同\""));
        var instructions = prompt.getValue().getMessages().getFirst();
        assertEquals("system", instructions.getRole());
        assertTrue(instructions.getContent().contains("JSON Schema"));
        assertTrue(instructions.getContent().contains("\"title\""));
        verifyNoInteractions(nativeTools);
    }

    @Test
    void unchangedTitleCompletesWithoutCommandOrTodo() {
        for (String original : List.of("原合同", "　原合同 ", "《原合同》")) {
            jdbc.update("UPDATE ct_contract SET title = ? WHERE id = ?", original, contractId);
            var result = propose("{\"title\":\"原合同\"}");

            assertEquals("SUCCEEDED", result.status());
            var run = runs.selectById(result.runId());
            assertEquals("SUCCEEDED", run.getStatus());
            assertEquals("业务已确认无需变更", run.getFinalAnswer());
            assertNotNull(run.getEndTime());
            assertNull(operations.selectById(result.runId()));
            assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
            assertEquals(original, title());
        }
    }

    @Test
    void titleUsesTheLockedTemplateSubjectAndRejectsUnsupportedFacts() {
        jdbc.update("INSERT INTO ct_template (id, name, category_id, current_version_id, tenant_id) VALUES (1, ?, ?, 2, ?)",
                "办公物资采购合同模板", CATEGORY, TENANT);
        jdbc.update("INSERT INTO ct_template_version (id, template_id, version_no, field_defs_json, tenant_id) VALUES (1, 1, 1, ?, ?)", """
                [{"key":"party_a","label":"甲方名称","type":"text"},{"key":"budget","label":"合同金额","type":"number"},
                 {"key":"custom_scope","label":"采购标的","type":"text"},{"key":"legacy_note","label":"备注","type":"text"}]
                """, TENANT);
        jdbc.update("INSERT INTO ct_template_version (id, template_id, version_no, field_defs_json, tenant_id) VALUES (2, 1, 2, ?, ?)",
                "[{\"key\":\"legacy_note\",\"label\":\"项目名称\",\"type\":\"text\"}]", TENANT);
        jdbc.update("UPDATE ct_contract SET title = ?, field_values_json = ? WHERE id = ?", "采购草稿", """
                {"party_a":"保密主体名称","budget":8675309,"custom_scope":"三楼会议室桌椅采购","legacy_note":"未锁定版本的字段"}
                """, contractId);

        for (String unsupported : List.of("三楼会议室桌椅销售合同", "办公设备采购合同", "2027年三楼会议室桌椅采购合同",
                "独家三楼会议室桌椅采购合同")) {
            var result = propose(json.writeValueAsString(Map.of("title", unsupported)));
            assertEquals("INVALID_OUTPUT", result.status());
            assertNull(operations.selectById(result.runId()));
            assertEquals(0L, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        }
        var accepted = propose("{\"title\":\"三楼会议室桌椅采购合同\"}");
        assertEquals("WAITING_APPROVAL", accepted.status());
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm, times(5)).chatForDecision(prompt.capture(), any(), any(), any(), any(Duration.class));
        for (var request : prompt.getAllValues()) {
            assertTrue(request.getContent().contains("\"业务主题\":\"三楼会议室桌椅采购\""));
            assertTrue(request.getContent().contains("\"推荐组合\":\"三楼会议室桌椅采购合同\""));
            assertTrue(request.getContent().contains("\"合同类型\":\"采购合同\""));
            assertTrue(List.of("保密主体名称", "8675309", "未锁定版本的字段").stream().noneMatch(request.getContent()::contains));
        }
        assertEquals("采购草稿", title());

        jdbc.update("UPDATE ct_contract SET title = ? WHERE id = ?", "2026年度采购草稿", contractId);
        assertEquals("INVALID_OUTPUT", propose("{\"title\":\"三楼会议室桌椅采购合同\"}").status());
        var annual = propose("{\"title\":\"2026年度三楼会议室桌椅采购合同\"}");
        assertEquals("WAITING_APPROVAL", annual.status());
    }

    @Test
    void titleUsesTheBusinessTopicSuppliedByTheUser() {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(response("{\"title\":\"机房改造服务合同\"}"));
        var result = controller.proposeTitle(contractId, new ContractDtos.TitleProposalRequest("  机房改造  ")).getData();
        assertEquals("WAITING_APPROVAL", result.status());
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm).chatForDecision(prompt.capture(), any(), any(), any(), any(Duration.class));
        assertTrue(prompt.getValue().getContent().contains("\"业务主题\":\"机房改造\""));
    }

    @Test
    void matchingSuggestionForStaleDraftCannotReportSuccess() {
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            jdbc.update("UPDATE ct_contract SET title = ? WHERE id = ?", "人工修订", contractId);
            return response("{\"title\":\"原合同\"}");
        });

        var result = controller.proposeTitle(contractId, null).getData();
        assertEquals("FAILED", result.status());
        assertNull(operations.selectById(result.runId()));
        assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        assertEquals("人工修订", title());
    }

    @Test
    void modelTimeoutRecordsReasonWithoutCreatingApproval() {
        var timeout = new ChatResponse();
        timeout.setSuccess(false);
        timeout.setErrorCode("TIMEOUT");
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(timeout);

        var result = controller.proposeTitle(contractId, null).getData();
        assertEquals("FAILED", result.status());
        assertEquals("Agent 运行超时", runs.selectById(result.runId()).getErrorMsg());
        assertEquals("MODEL_TIMEOUT", runs.selectById(result.runId()).getFailureCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE run_id = ? "
                + "AND node_name = 'decision' AND status = 'FAILED' AND model_id = 9", Integer.class, result.runId()));
        assertNull(operations.selectById(result.runId()));
        assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        assertEquals("原合同", title());
        verify(llm).chatForDecision(any(), any(), any(), any(), any(Duration.class));
        verifyNoInteractions(nativeTools);
    }

    @Test
    void workflowReadsScopedEvidenceAndUsesTheSameTypedRuntime() {
        var scope = new InstanceDiagnosisAgent.Scope(REQUESTER, TENANT, "42");
        var evidence = new InstanceDiagnosisAgent.Evidence(Map.of("reference", "D1"), "领域证据", "一条失败投递");
        var access = new InstanceDiagnosisAgent.EvidenceAccess(tool -> evidence, (conclusion, observations) ->
                observations.size() == 1 && observations.getFirst().evidence().equals(evidence)
                        && conclusion.references().equals(List.of("D1")) ? "已核验终态投递结果" : null);
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "TERMINAL_DELIVERIES", "args", Map.of()))));
        var valid = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D1\"]}"));
        var unsupported = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D9\"]}"));
        var invalid = response(Map.of("action", "final", "answer", "{}"));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class)))
                .thenReturn(read, valid, read, invalid, read, unsupported, valid);
        var success = diagnosis.investigate(scope, access);
        assertEquals(InstanceDiagnosisAgent.Focus.DELIVERY_FAILED, success.conclusion().focus());
        assertEquals(List.of("D1"), success.conclusion().references());
        var completed = runs.selectById(success.runId());
        assertEquals("SUCCEEDED", completed.getStatus());
        assertEquals("已核验终态投递结果", completed.getFinalAnswer());
        assertEquals("JSON", json.readTree(completed.getExecutionProfile()).path("decisionProtocol").asText());
        for (String reason : List.of("模型输出结构校验失败", "模型结论未满足业务完成条件")) {
            var fallback = diagnosis.investigate(scope, access);
            assertNull(fallback.conclusion());
            assertEquals(evidence, fallback.observations().getFirst().evidence());
            var rejected = runs.selectById(fallback.runId());
            assertEquals("INVALID_OUTPUT", rejected.getStatus());
            assertEquals(reason, rejected.getErrorMsg());
            assertEquals(reason.startsWith("模型输出") ? "INVALID_FORMAT" : "BUSINESS_REJECTED", rejected.getFailureCode());
            assertNull(rejected.getFinalAnswer());
        }
        var noEvidence = diagnosis.investigate(scope, access);
        assertTrue(noEvidence.observations().isEmpty());
        assertNull(noEvidence.conclusion());
        assertEquals("INVALID_OUTPUT", runs.selectById(noEvidence.runId()).getStatus());
        var models = ArgumentCaptor.forClass(AiModelConfig.class);
        verify(llm, times(7)).chatForDecision(any(), models.capture(), any(), any(), any(Duration.class));
        verifyNoInteractions(nativeTools);
        assertTrue(models.getAllValues().stream().allMatch(model -> model.getThinkingDisabled() == 0));
    }

    /** 仅显式开启时使用真实模型。合同、用户、回调和写操作均在隔离测试库内。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "FORGE_AGENT_EVAL_ENABLED", matches = "1")
    void evaluateConfiguredProvider() {
        var eval = new AgentProviderEval(decisionModel, json);
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call ->
                eval.call(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4)));
        var template = new TemplateDtos.CreateRequest();
        template.setName("设备采购模板");
        template.setCategoryId(CATEGORY);
        Long templateId = templates.create(template).getData();
        var draftVersion = new TemplateDtos.VersionSaveRequest();
        draftVersion.setContentHtml("<p>设备交付与验收</p>");
        draftVersion.setFieldDefs(List.of());
        Long versionId = templates.saveVersion(templateId, draftVersion).getData();
        jdbc.update("UPDATE ct_contract SET template_id = ?, template_version_id = ? WHERE id = ?", templateId, versionId, contractId);

        long failures = eval.measure("contract-title", this::evaluateTitle)
                + eval.measure("contract-template", this::evaluateTemplate)
                + eval.measure("workflow-diagnosis", this::evaluateDiagnosis);
        assertEquals(0, failures, "至少一个真实模型样例未通过，查看 AI_EVAL 汇总");
    }

    private String evaluateTitle() {
        login(REQUESTER, TENANT, "contract:contract:update");
        var response = controller.proposeTitle(contractId, new ContractDtos.TitleProposalRequest("校园雨水监测设备")).getData();
        if (!"WAITING_APPROVAL".equals(response.status())) return response.status();
        var command = json.readTree(operations.selectById(response.runId()).getCommandJson());
        String suggested = command.path("title").asText();
        return suggested.contains("雨水监测") && suggested.contains("采购") && "原合同".equals(title()) ? "PASS" : "QUALITY";
    }

    private String evaluateTemplate() {
        loginDraftOwner();
        var response = templates.draftPreview(new TemplateDtos.AiDraftRequest(CATEGORY,
                "起草办公用品采购模板，涵盖标的、验收、付款、违约与签署。甲乙方、日期和金额使用变量。")).getData();
        if (!"SUCCEEDED".equals(response.status())) return response.status();
        String text = Jsoup.parseBodyFragment(response.draft().contentHtml()).text();
        return text.contains("签署") && text.contains("盖章") && text.contains("验收") ? "PASS" : "QUALITY";
    }

    private String evaluateDiagnosis() {
        login(REQUESTER, TENANT, "workflow:instance:query", "workflow:callback:query");
        UserContext.get().setAccountType(1);
        var ended = new ProcessInstanceResponse();
        ended.setId("42");
        ended.setProcessDefinitionKey("synthetic_purchase");
        ended.setEndTime(LocalDateTime.now().minusMinutes(5));
        var failed = new WfCallbackRecord();
        failed.setId(56L);
        failed.setCallbackId(8L);
        failed.setStatus("FAILED");
        failed.setHttpStatus(503);
        failed.setCreateTime(ended.getEndTime().plusSeconds(10));
        when(workflowInstances.getInstanceById("42")).thenReturn(ended);
        when(callbackRecords.selectList(any())).thenReturn(List.of(failed));
        var result = workflowController.diagnose("42").getData();
        if (result.diagnosisMode() == InstanceDiagnosisResponse.DiagnosisMode.AGENT) {
            return result.citedRecordIds().contains("56") ? "PASS" : "QUALITY";
        }
        return result.runId() == null ? "RULE_FALLBACK" : runs.selectById(result.runId()).getStatus();
    }

    @Test
    void rejectsWithoutExecuting() {
        var todo = pending();
        login(OWNER, TENANT);
        inbox.handleTodo(todo.getId(), false, "保留原标题");
        newWorker().recover();
        assertEquals("REJECTED", operations.selectById(todo.getRunId()).getStatus());
        assertEquals("CANCELLED", runs.selectById(todo.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void rechecksDraftSnapshotAndRequesterPermission() {
        var stale = pending();
        approve(stale);
        jdbc.update("UPDATE ct_contract SET remark = '人工修订' WHERE id = ?", contractId);
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(stale.getRunId()).getStatus());
        login(REQUESTER, TENANT);
        var revoked = pending();
        approve(revoked);
        when(users.getUserPermissionCodes(requester)).thenReturn(List.of());
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(revoked.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void rollsBackDomainWriteAndRetriesFrozenCommand() {
        var todo = pending();
        approve(todo);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("模拟业务写入后事务中断");
        }).doCallRealMethod().when(agent).execute(eq(todo.getRunId()), any(), any(), eq(OWNER));
        newWorker().recover();
        assertEquals("原合同", title());
        assertEquals("READY", operations.selectById(todo.getRunId()).getStatus());
        assertNull(runs.selectById(todo.getRunId()).getFinalAnswer());
        assertEquals(1, operations.selectById(todo.getRunId()).getAttempts());
        jdbc.update("UPDATE ai_agent_operation SET next_attempt = '2000-01-01' WHERE run_id = ?", todo.getRunId());
        newWorker().recover();
        assertEquals("采购合同", title());
        assertEquals("SUCCEEDED", runs.selectById(todo.getRunId()).getStatus());
        verify(llm, times(1)).chatForDecision(any(), any(), any(), any(), any(Duration.class));
    }

    @Test
    void toolCatalogPublishesBusinessToolsAndKeepsTitleSuggestionScoped() {
        var configService = new AiAgentConfigServiceImpl(configs, json, tenants, catalog, skills);
        var tools = new AgentToolCatalogService(new ToolRegistry(List.of()), catalog, configService, json);

        var directory = tools.list();
        assertEquals(List.of("APPROVAL_TIMELINE", "CALLBACK_SUBSCRIPTIONS", "MCP_CALLBACK_RECEIPT",
                        "TERMINAL_DELIVERIES", "contract_reference_clauses"),
                directory.stream().map(tool -> tool.definition().code()).toList());
        assertTrue(directory.stream().filter(tool -> "workflow".equals(tool.definition().module()))
                .allMatch(tool -> tool.agents().getFirst().code().equals(diagnosis.spec().code())));
        assertEquals("contract-template-draft", directory.getLast().agents().getFirst().code());
        var title = configService.listAll().stream().filter(config -> agent.spec().code().equals(config.getAgentCode())).findFirst().orElseThrow();
        assertTrue(tools.get(title.getId()).tools().isEmpty());
    }

    @Test
    void skillEditorChecksStaleWritesAndKeepsBusinessRulesAndApproval() {
        var service = transactional(new AiAgentConfigServiceImpl(configs, json, tenants, catalog, skills));
        var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getAgentCode, agent.spec().code()));
        var id = config.getId();
        var selected = List.of("action-list@1", "evidence-check@1");
        UserContext.get().setAccountType(2);
        assertTrue(service.getSkills(id).bindings().isEmpty());
        service.updateSkills(id, new AgentSkillUpdateRequest(List.of(), selected));
        var stale = new AgentSkillUpdateRequest(List.of(), List.of("incident-analysis@1"));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.updateSkills(id, stale)).getCode());
        assertThrows(BusinessException.class, () -> service.updateSkills(id,
                new AgentSkillUpdateRequest(selected, List.of("missing@42"))));

        // 普通配置更新和重新注册都不能绕过技能校验或覆盖先前的改绑。
        config.setSkillBindings(List.of("incident-analysis@1"));
        configs.updateById(config);
        catalog.run(null);
        assertEquals(selected, service.getSkills(id).bindings());
        var summary = json.readTree(json.writeValueAsString(configs.selectById(id)));
        assertFalse(summary.has("skillBindings"));
        assertEquals(2, summary.path("skillCount").asInt());

        UserContext.get().setAccountType(1);
        var todo = pending();
        assertEquals("原合同", title());
        var prompt = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm).chatForDecision(prompt.capture(), any(), any(), any(), any(Duration.class));
        var rules = prompt.getValue().getMessages().getFirst().getContent();
        assertTrue(rules.contains("【行动清单】"));
        assertTrue(rules.indexOf("【行动清单】") < rules.indexOf("【证据核对】"));
        assertTrue(rules.indexOf("【证据核对】") < rules.indexOf("JSON Schema"));
        assertFalse(prompt.getValue().getContent().contains("【证据核对】"));
        var profile = json.readTree(runs.selectById(todo.getRunId()).getExecutionProfile());
        assertEquals("action-list@1", profile.path("skills").get(0).path("ref").asText());
        assertEquals(64, profile.path("skills").get(0).path("sha256").asText().length());
        assertTrue(profile.has("requiredPromptVersion"));
        assertTrue(profile.has("timeoutSeconds"));

        UserContext.get().setAccountType(2);
        service.updateSkills(id, new AgentSkillUpdateRequest(selected, List.of()));
        assertTrue(service.getSkills(id).bindings().isEmpty());
    }

    @Test
    void revokedTenantSkillStopsAnApprovedBusinessWriteBeforeExecution() {
        var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getAgentCode, agent.spec().code()));
        var hash = AgentSkillCatalog.fingerprint("review-flow", "核验方法", "核对", "先核验编号");
        jdbc.update("INSERT INTO ai_skill_version (skill_code,skill_name,description,instructions,content_hash,"
                + "skill_ref,version_no,state,author_id,reviewer_id) VALUES ('review-flow','核验方法','核对',"
                + "'先核验编号',?,'review-flow@1',1,'ACTIVE',71,72)", hash);
        jdbc.update("INSERT INTO ai_skill_grant(tenant_id,skill_ref,granted) VALUES (?,'review-flow@1',1)", TENANT);
        jdbc.update("INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings) VALUES (?,0,?,?)",
                TENANT, config.getId(), json.writeValueAsString(List.of("platform:review-flow@1")));
        var todo = pending();
        var profile = json.readTree(runs.selectById(todo.getRunId()).getExecutionProfile());
        assertEquals("platform:review-flow@1", profile.path("skills").get(0).path("ref").asText());
        assertEquals(String.valueOf(TENANT), profile.path("skillTenant").asText());
        assertTrue(profile.has("requiredPromptVersion"));
        assertTrue(profile.has("timeoutSeconds"));
        approve(todo);
        // 审批后改绑也不能绕过原版本的撤销。后台执行器只能使用待办所属运行的快照。
        jdbc.update("UPDATE ai_tenant_skill_binding SET bindings='[]' WHERE tenant_id=?", TENANT);
        jdbc.update("UPDATE ai_skill_grant SET granted=0 WHERE tenant_id=?", TENANT);
        newWorker().recover();
        assertEquals("原合同", title());
        assertEquals("FAILED", operations.selectById(todo.getRunId()).getStatus());
        assertEquals("FAILED", runs.selectById(todo.getRunId()).getStatus());
        verify(agent, never()).execute(eq(todo.getRunId()), any(), any(), eq(OWNER));
    }

    @Test
    void registrationPreservesAdminSettingsAndRestoresDeclaredTools() {
        var config = configs.selectOne(new LambdaQueryWrapper<AiAgentConfig>().eq(AiAgentConfig::getAgentCode, agent.spec().code()));
        var service = new AiAgentConfigServiceImpl(configs, json, tenants, catalog, skills);
        UserContext.get().setAccountType(2);
        var invalid = new AiAgentConfig();
        invalid.setAllowedTools("[\"sql_query\"]");
        assertThrows(BusinessException.class, () -> service.update(config.getId(), invalid));
        var budget = new AiAgentConfig();
        budget.setMaxSteps(agent.spec().maxSteps() + 1);
        assertThrows(BusinessException.class, () -> service.update(config.getId(), budget));
        var update = new AiAgentConfig();
        update.setSystemPrompt("保留现有业务提示词");
        update.setTimeoutSeconds(8);
        service.update(config.getId(), update);
        jdbc.update("UPDATE ai_agent_config SET allowed_tools = ? WHERE id = ?", "[\"old_tool\"]", config.getId());
        catalog.run(null);
        var refreshed = configs.selectById(config.getId());
        assertEquals("保留现有业务提示词", refreshed.getSystemPrompt());
        assertEquals(8, refreshed.getTimeoutSeconds());
        assertTrue(json.readTree(refreshed.getAllowedTools()).isEmpty());
    }

    @Test
    void incompatibleCommandVersionCannotWrite() {
        var todo = pending();
        approve(todo);
        jdbc.update("UPDATE ai_agent_operation SET command_version = 42 WHERE run_id = ?", todo.getRunId());
        newWorker().recover();
        assertEquals("FAILED", runs.selectById(todo.getRunId()).getStatus());
        assertEquals("原合同", title());
    }

    @Test
    void fencedModelTitleCreatesApprovalForDraftCreator() {
        String answer = """
                ```json
                {
                  "title": "春季办公室文具采购合同"
                }
                ```
                """;
        var result = propose(answer);

        assertEquals("WAITING_APPROVAL", result.status());
        var todo = todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId()));
        assertTrue(todo.getContent().contains("春季办公室文具采购合同"));
        assertEquals("原合同", title());
        approve(todo);
        newWorker().recover();
        assertEquals("春季办公室文具采购合同", title());
    }

    @Test
    void invalidResultCannotCreateCommandOrTodo() {
        String fenced = "```json\n{\"title\":\"建议\"}\n```";
        for (String invalid : List.of("{\"title\":17}", "{\"title\":\"建议\",\"owner\":2}", "{\"title\":\" \"}",
                "```json\n{\"title\":17}\n```", "```json\n{\"title\":\"建议\",\"owner\":2}\n```",
                fenced + "\n" + fenced, fenced + "\n说明", "标题如下：\n" + fenced)) {
            var result = propose(invalid);
            assertEquals("INVALID_OUTPUT", result.status());
            assertEquals("INVALID_OUTPUT", runs.selectById(result.runId()).getStatus());
            assertNull(operations.selectById(result.runId()));
            assertEquals(0, todos.selectCount(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, result.runId())));
        }
    }
}
