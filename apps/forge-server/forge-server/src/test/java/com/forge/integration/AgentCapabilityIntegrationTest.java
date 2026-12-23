package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.CryptoUtils;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.application.ApplicationCatalog;
import com.forge.modules.ai.agent.application.ApplicationService;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.controller.admin.AgentCapabilityController;
import com.forge.modules.ai.controller.admin.AgentCreationController;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.ToolUpdate;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.Draft;
import com.forge.modules.ai.dto.agent.AgentCapabilityDtos.TrialRequest;
import com.forge.modules.ai.dto.agent.AgentCreationDtos;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.agent.evaluation.EvaluationOverlay;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiApplicationPreferenceMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AgentAccessService;
import com.forge.modules.ai.service.AgentCapabilityService;
import com.forge.modules.ai.service.AgentCapabilityTrialService;
import com.forge.modules.ai.service.AgentCreationService;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.framework.ai.ContractTitleAgent;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 H2、租户拦截器、权限及事务代理。模型仅返回虚构内容，任何工具执行均导致测试失败。 */
class AgentCapabilityIntegrationTest {
    private static final String QUERY = "ai:agent:query";
    private static final String EDIT = "ai:agent:config";
    private static final String RUN = "ai:agent:run";
    private static final String TRIAL = "ai:agent:trial";
    private final LlmClient llm = mock(LlmClient.class);
    private final AiModelConfig model = new AiModelConfig();
    private JsonMapper json;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private AiAgentConfigServiceImpl configs;
    private AgentCapabilityController api;
    private AgentCreationController creation;
    private ApplicationService applications;
    private AgentAccessService access;
    private final CryptoUtils crypto = new CryptoUtils("creation-test");
    private long businessId;

    @BeforeEach
    void setup() throws Exception {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        json = builder.build();
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(data);
        db = new JdbcTemplate(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var tenants = new TenantProperties();
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill_version"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentAccessMapper.xml"));
        factory.setPlugins(plugin);
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiAgentConfigMapper.class, AiSkillVersionMapper.class, AiSkillGrantMapper.class,
                AiTenantSkillBindingMapper.class, AiTenantSkillVersionMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        login(7, 2, QUERY, EDIT, RUN, TRIAL, "ai:tenant-skill:query", "ai:tenant-skill:bind");
        db.update("INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key,model_bindings,skill_bindings) VALUES "
                + "(1,'conversational-assistant','助手','conversational-assistant',?,?)",
                "{\"decision\":{\"modelType\":\"text\"}}", "[\"action-list@1\"]");
        var agents = session.getMapper(AiAgentConfigMapper.class);
        var catalog = new AgentCatalog(List.of(new ContractTitleAgent(null, null, null),
                new ContractTemplateDraftAgent()), agents, json);
        catalog.run(null);
        businessId = db.queryForObject("SELECT id FROM ai_agent_config WHERE agent_code='contract-draft-title'", Long.class);
        var versions = session.getMapper(AiSkillVersionMapper.class);
        var skills = new AgentSkillCatalog(versions, new TenantSkillCatalog(versions,
                session.getMapper(AiTenantSkillVersionMapper.class), session.getMapper(AiSkillGrantMapper.class),
                session.getMapper(AiTenantSkillBindingMapper.class), tenants, json));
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
        var grants = session.getMapper(AiAgentAccessMapper.class);
        var policy = new AgentAccessPolicy(grants, null, null, tenants, null);
        var tools = new ToolRegistry(List.of(new CallerTool()), null, null, policy);
        access = managed(new AgentAccessService(tenants, grants, agents, null, policy,
                new AgentToolCatalogService(tools, catalog, configs, json)));
        var capabilities = new AgentCapabilityService(configs, agents, models, resolver, catalog, tools,
                skills, tenants, new AgentProperties(), module, json, mock(EvaluationOverlay.class));
        var trials = managed(new AgentCapabilityTrialService(capabilities, resolver, llm));
        var proxy = new ProxyFactory(new AgentCapabilityController(capabilities, trials));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AgentCapabilityController) proxy.getProxy();
        applications = new ApplicationService(new ApplicationCatalog(tenants, agents, null, null, catalog, null, () -> true),
                mock(AiApplicationPreferenceMapper.class));
        var service = managed(new AgentCreationService(tenants, capabilities, trials, agents, crypto));
        var wizard = new ProxyFactory(new AgentCreationController(service));
        wizard.setProxyTargetClass(true);
        wizard.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        creation = (AgentCreationController) wizard.getProxy();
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

    private Draft draft(int steps, int seconds) {
        return new Draft("新名称", null, "仅在编辑中出现", "样例 {input}", "{\"decision\":{\"modelId\":9}}",
                steps, 1, seconds, null);
    }

    @Test
    void previewUsesRealDefinitionsAndDoesNotPersistOrLeakTheProposedPrompt() {
        var before = api.get(businessId, false).getData();
        assertEquals("contract.draft.title", before.sources().getFirst());
        assertTrue(before.approvalRequired());
        assertEquals(30, before.ceiling().timeoutSeconds());
        assertEquals("title", before.phases().getFirst().code());
        assertEquals("拟定合同标题", before.phases().getFirst().name());
        assertEquals(20, before.phases().getFirst().timeoutSeconds());
        assertEquals(700, before.phases().getFirst().maxTokens());
        var after = api.preview(businessId, false, draft(1, 6)).getData();
        assertEquals(6, after.budget().timeoutSeconds());
        assertEquals(6, after.phases().getFirst().timeoutSeconds());
        assertEquals("ID", after.models().getFirst().binding());
        assertTrue(after.changes().stream().anyMatch(change -> change.field().equals("任务指导")));
        assertFalse(json.writeValueAsString(after).contains("仅在编辑中出现"));
        assertFalse(json.writeValueAsString(after).contains("secret-test-marker"));
        assertEquals(before, api.get(businessId, false).getData());
        assertThrows(BusinessException.class, () -> api.preview(businessId, false, draft(2, 6)));
        assertThrows(BusinessException.class, () -> api.preview(businessId, false, draft(1, 31)));
        assertThrows(BusinessException.class, () -> api.get(businessId, true));
        assertThrows(RuntimeException.class, () -> json.readValue("{\"allowedTools\":[\"other\"]}", Draft.class));
        verifyNoInteractions(llm);
    }

    @Test
    void platformWithoutTenantCanEditDefaultsButCannotInspectTenantSkillsOrRunModels() {
        TenantContextHolder.clear();
        db.update("INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings) VALUES (7,0,1,'[]')");
        var view = api.get(1, false).getData();
        assertTrue(view.globalOnly());
        assertTrue(view.inherited());
        assertTrue(view.tools().isEmpty());
        assertEquals(1, view.skillCount());
        assertTrue(api.preview(businessId, false, draft(1, 6)).getData().globalOnly());
        assertThrows(BusinessException.class, () -> api.trial(1, false, new TrialRequest(null, view.fingerprint(), null, "样例")));
        verifyNoInteractions(llm);
    }

    @Test
    void currentCallerAndTenantControlToolsAndSkillVisibility() {
        var conversation = api.get(1, false).getData();
        assertEquals("caller", conversation.tools().getFirst().code());
        assertTrue(conversation.models().getFirst().fastResponse());
        assertEquals("DECISION", conversation.models().get(1).binding());
        assertEquals("action-list@1", conversation.skills().getFirst().ref());
        var scheduled = api.get(1, true).getData();
        assertTrue(scheduled.tools().isEmpty());
        assertFalse(scheduled.models().getFirst().fastResponse());
        db.update("INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings) VALUES (7,0,1,?)",
                "[\"builtin:evidence-check@1\"]");
        var tenant = api.get(1, false).getData();
        assertFalse(tenant.inherited());
        assertEquals("builtin:evidence-check@1", tenant.skills().getFirst().ref());
        login(7, 1, QUERY, TRIAL, RUN);
        var restricted = api.get(1, false).getData();
        assertTrue(restricted.skills().isEmpty());
        assertFalse(restricted.issues().isEmpty());
        assertThrows(BusinessException.class, () -> api.trial(1, false, new TrialRequest(null, restricted.fingerprint(), null, "示例")));
        login(8, 1, QUERY, RUN, TRIAL, "ai:tenant-skill:query", "ai:tenant-skill:bind");
        assertTrue(api.get(1, false).getData().inherited());
        assertThrows(BusinessException.class, () -> api.trial(1, false, new TrialRequest(null, tenant.fingerprint(), null, "示例")));
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> api.get(1, false));
        verifyNoInteractions(llm);
    }

    @Test
    void trialDoesNotExecuteModelInstructionsOrWriteRunsAndUsesTheNarrowestBudget() {
        var patch = draft(1, 6);
        model.setMaxTokens(180);
        var preview = api.preview(businessId, false, patch).getData();
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            ChatRequest chat = call.getArgument(0);
            assertTrue(chat.getMessages().getFirst().getContent().contains("仅在编辑中出现"));
            assertTrue(chat.getMessages().getFirst().getContent().contains("JSON Schema"));
            assertEquals("样例 虚构合同", chat.getContent());
            assertEquals(180, chat.getMaxTokens());
            var answer = new ChatResponse();
            answer.setSuccess(true);
            answer.setContent("{\"tool\":\"rename\"}");
            return answer;
        });
        var request = new TrialRequest(patch, preview.fingerprint(), "title", "虚构合同");
        var result = tx.execute(status -> api.trial(businessId, false, request).getData());
        assertEquals("{\"tool\":\"rename\"}", result.output());
        assertEquals(6, result.timeoutSeconds());
        verify(llm).chatForDecision(any(), any(), any(), any(), eq(Duration.ofSeconds(6)));
        for (String table : List.of("ai_agent_run", "ai_agent_todo", "ai_agent_operation", "ai_tenant_skill_binding")) {
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
        }
        assertEquals(30, configs.getById(businessId).getTimeoutSeconds());
    }

    @Test
    void independentPermissionsAreRequiredEvenForTrialDrafts() {
        login(7, 1, QUERY);
        var view = api.get(1, false).getData();
        var trial = new TrialRequest(null, view.fingerprint(), null, "样例");
        assertThrows(AccessDeniedException.class, () -> api.trial(1, false, trial));
        assertThrows(AccessDeniedException.class, () -> api.preview(businessId, false, draft(1, 5)));
        login(7, 1, QUERY, TRIAL);
        assertThrows(AccessDeniedException.class, () -> api.trial(1, false, trial));
        login(7, 1, QUERY, TRIAL, RUN, EDIT);
        assertThrows(BusinessException.class, () -> api.preview(businessId, false, draft(1, 5)));
        assertEquals(403, assertThrows(BusinessException.class, () -> api.trial(businessId, false,
                new TrialRequest(draft(1, 5), view.fingerprint(), "title", "样例"))).getCode());
        login(7, 1, RUN, TRIAL);
        assertThrows(AccessDeniedException.class, () -> api.get(1, false));
        verifyNoInteractions(llm);
    }

    @Test
    void unavailableExplicitSummaryShowsTheActualDecisionFallbackAndChangingTheProviderInvalidatesTrial() {
        db.update("UPDATE ai_agent_config SET model_bindings=? WHERE id=1",
                json.writeValueAsString(Map.of("decision", Map.of("modelType", "text"), "summary", Map.of("modelId", 99))));
        var view = api.get(1, false).getData();
        assertEquals("DECISION", view.models().get(1).binding());
        assertEquals(model.getId(), view.models().get(1).modelId());
        model.setApiEndpoint("https://example.invalid/private-deployment");
        assertFalse(json.writeValueAsString(api.get(1, false).getData()).contains("private-deployment"));
        assertEquals(409, assertThrows(BusinessException.class, () -> api.trial(1, false,
                new TrialRequest(null, view.fingerprint(), null, "样例"))).getCode());
        verifyNoInteractions(llm);
    }

    @Test
    void invalidBindingsAndOverBudgetSettingsAreRejectedByBothPreviewAndSave() {
        for (var invalid : List.of("[]", "not-json", "{\"decision\":{\"modelId\":0,\"modelType\":\"text\"}}")) {
            var draft = new Draft(null, null, null, null, invalid, null, null, null, null);
            assertThrows(BusinessException.class, () -> api.preview(businessId, false, draft));
            var update = new AiAgentConfig();
            update.setModelBindings(invalid);
            assertThrows(BusinessException.class, () -> configs.update(businessId, update));
        }
        var update = new AiAgentConfig();
        update.setToolsPerStep(2);
        assertThrows(BusinessException.class, () -> configs.update(businessId, update));
        assertEquals(1, configs.getById(businessId).getToolsPerStep());
        verifyNoInteractions(llm);
    }

    @Test
    void revokedGrantAfterPreviewStopsTrialBeforeModelCall() {
        var hash = AgentSkillCatalog.fingerprint("check-grant", "核对", "演示", "请核对");
        db.update("INSERT INTO ai_skill_version (skill_code,skill_name,description,instructions,content_hash,"
                + "skill_ref,version_no,state,author_id,reviewer_id) VALUES ('check-grant','核对','演示',"
                + "'请核对',?,'check-grant@1',1,'ACTIVE',71,72)", hash);
        db.update("INSERT INTO ai_skill_grant(tenant_id,skill_ref,granted) VALUES (7,'check-grant@1',1)");
        db.update("INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings) VALUES (7,0,1,?)",
                json.writeValueAsString(List.of("platform:check-grant@1")));
        var before = api.get(1, false).getData();
        assertTrue(before.issues().isEmpty());
        db.update("UPDATE ai_skill_grant SET granted=0 WHERE tenant_id=7");
        assertThrows(BusinessException.class, () -> api.trial(1, false,
                new TrialRequest(null, before.fingerprint(), null, "样例")));
        var after = api.get(1, false).getData();
        assertFalse(after.issues().isEmpty());
        assertTrue(after.skills().isEmpty());
        verifyNoInteractions(llm);
    }

    @Test
    void staleConfigDisabledAgentAndChangedModelBlockTrial() {
        var before = api.get(businessId, false).getData();
        var request = new TrialRequest(null, before.fingerprint(), "title", "样例");
        var invalid = new TrialRequest(null, before.fingerprint(), "other", "样例");
        assertThrows(BusinessException.class, () -> api.trial(businessId, false, invalid));
        model.setMaxTokens(100);
        assertEquals(409, assertThrows(BusinessException.class, () -> api.trial(businessId, false, request)).getCode());
        var change = new AiAgentConfig();
        change.setStatus(0);
        configs.update(businessId, change, before.revision());
        assertEquals(409, assertThrows(BusinessException.class, () -> configs.update(businessId, change, before.revision())).getCode());
        var disabled = api.get(businessId, false).getData();
        assertFalse(disabled.enabled());
        assertThrows(BusinessException.class, () -> api.trial(businessId, false,
                new TrialRequest(null, disabled.fingerprint(), "title", "样例")));
        verifyNoInteractions(llm);
    }

    private AgentCreationDtos.Draft meeting(String name) {
        return new AgentCreationDtos.Draft("meeting", name, "会议材料", "只提取事项", null, 4, List.of("action-list@1"));
    }

    /** 同一模型样本覆盖创建前试跑，不能进入对话、工具或正式运行。 */
    private AgentCreationDtos.Tested testDraft(AgentCreationDtos.Draft draft) {
        var view = creation.preview(draft).getData();
        when(llm.chatForDecision(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            ChatRequest chat = inv.getArgument(0);
            assertEquals("TRIAL", chat.getCostOrigin().source());
            assertEquals(7L, chat.getCostOrigin().tenantId());
            assertNull(chat.getCostOrigin().agentId());
            assertEquals(draft.skillBindings(), chat.getCostOrigin().skills());
            assertTrue(chat.getMessages().getFirst().getContent().contains(draft.systemPrompt()));
            assertEquals("虚构会议", chat.getContent());
            assertNull(inv.getArgument(2));
            assertNull(inv.getArgument(3));
            var answer = new ChatResponse();
            answer.setSuccess(true);
            answer.setContent("完成纪要");
            return answer;
        });
        return tx.execute(status -> creation.trial(new AgentCreationDtos.TrialRequest(draft, view.fingerprint(), "虚构会议")).getData());
    }

    @Test
    void wizardPublishesOnlyAfterTrialAndDefaultsToNoToolsEvenForNewTenants() {
        var draft = meeting("独立纪要");
        int before = configs.listAll().size();
        assertEquals(List.of("meeting", "documents", "github", "blank"),
                creation.templates().getData().stream().map(AgentCreationDtos.Template::code).toList());
        var view = creation.preview(draft).getData();
        assertEquals(9L, view.models().getFirst().modelId());
        assertEquals("DECISION", view.models().get(1).binding());
        assertEquals("action-list@1", view.skills().getFirst().ref());
        assertTrue(view.tools().isEmpty());
        assertFalse(json.writeValueAsString(view).contains("secret-test-marker"));
        assertThrows(BusinessException.class, () -> creation.publish(new AgentCreationDtos.Publish(draft, view.fingerprint())));
        verifyNoInteractions(llm);
        var tested = testDraft(draft);
        assertEquals("完成纪要", tested.result().output());
        assertEquals(before, configs.listAll().size());
        var request = new AgentCreationDtos.Publish(draft, tested.receipt());
        var created = creation.publish(request).getData();
        assertEquals(409, assertThrows(BusinessException.class, () -> creation.publish(request)).getCode());
        assertEquals(before + 1, configs.listAll().size());
        var saved = configs.getById(created.id());
        assertEquals(1, saved.getStatus());
        assertEquals("meeting", saved.getCreationTemplate());
        assertEquals(AiAgentConfig.MODE_LEGACY, saved.getExecutionMode());
        assertEquals("conversational-assistant", saved.getGraphKey());
        assertEquals("独立纪要", saved.getAgentName());
        assertEquals(draft.skillBindings(), saved.getSkillBindings());
        assertTrue(configs.listEnabled().stream().anyMatch(item -> created.id().equals(item.getId())));
        assertFalse(json.writeValueAsString(saved).contains("虚构会议"));
        for (var table : List.of("ai_agent_run", "ai_agent_todo", "ai_agent_access", "ai_tenant_skill_binding")) {
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
        }
        assertTrue(api.get(created.id(), false).getData().tools().isEmpty());
        assertEquals("caller", api.get(1, false).getData().tools().getFirst().code());
        // 首次打开白名单不预选工具。显式授权、并发保存和撤销均走正式的版本校验。
        var initial = access.tools(created.id());
        assertTrue(initial.codes().isEmpty());
        assertEquals(0, initial.revision());
        var grant = new ToolUpdate(initial.revision(), List.of("caller"));
        access.updateTools(created.id(), grant);
        assertThrows(BusinessException.class, () -> access.updateTools(created.id(), grant));
        assertEquals("caller", api.get(created.id(), false).getData().tools().getFirst().code());
        login(8, 2, QUERY, EDIT, RUN, TRIAL);
        assertTrue(api.get(created.id(), false).getData().tools().isEmpty());
        assertTrue(access.tools(created.id()).codes().isEmpty());
        login(7, 2, QUERY, EDIT, RUN, TRIAL);
        access.updateTools(created.id(), new ToolUpdate(1, List.of()));
        assertTrue(api.get(created.id(), false).getData().tools().isEmpty());
        var patch = new AiAgentConfig();
        patch.setCreationTemplate("other");
        patch.setAgentName("改名");
        configs.update(created.id(), patch);
        assertEquals("meeting", configs.getById(created.id()).getCreationTemplate());
        verify(llm).chatForDecision(any(), any(), any(), any(), any());
    }

    @Test
    void wizardDoesNotGrantChatAccessAndDirectoryReflectsTheCurrentRole() {
        var draft = meeting("应用目录测试");
        var created = creation.publish(new AgentCreationDtos.Publish(draft, testDraft(draft).receipt())).getData();
        String key = "agent:" + created.id();
        login(8, 0, "ai:application:query", "ai:chat:list", "ai:chat:query", "ai:chat:create", QUERY);
        assertTrue(applications.directory().entries().stream().noneMatch(entry -> key.equals(entry.key())));
        login(8, 0, "ai:application:query", "ai:chat:list", "ai:chat:query", "ai:chat:create", QUERY, RUN);
        var app = applications.directory().entries().stream().filter(entry -> key.equals(entry.key())).findFirst().orElseThrow();
        assertEquals("AGENT", app.category());
        assertEquals(draft.agentName(), app.name());
        assertEquals(draft.description(), app.description());
        assertFalse(json.writeValueAsString(app).contains(draft.systemPrompt()));
    }

    @Test
    void wizardRejectsExpiredReceiptAndConcurrentPublishCreatesOnlyOneAgent() throws Exception {
        var draft = meeting("并发确认");
        var tested = testDraft(draft);
        var expired = (ObjectNode) json.readTree(crypto.decrypt(tested.receipt()));
        expired.put("expiresAt", 1);
        var invalid = new AgentCreationDtos.Publish(draft, crypto.encrypt(json.writeValueAsString(expired)));
        assertEquals(409, assertThrows(BusinessException.class, () -> creation.publish(invalid)).getCode());
        var request = new AgentCreationDtos.Publish(draft, tested.receipt());
        // 两个独立事务在同一时刻确认，模拟两个页面同时提交相同的试跑凭证。
        var barrier = new CyclicBarrier(2);
        Callable<Integer> publish = () -> {
            try {
                login(7, 2, QUERY, EDIT, RUN, TRIAL);
                barrier.await(5, TimeUnit.SECONDS);
                creation.publish(request);
                return 200;
            } catch (BusinessException rejected) {
                return rejected.getCode();
            } finally {
                clear();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(publish);
            var b = pool.submit(publish);
            assertEquals(Set.of(200, 409), Set.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)));
        }
        assertEquals(1, configs.listAll().stream().filter(item -> item.getCreationTemplate() != null).count());
        verify(llm).chatForDecision(any(), any(), any(), any(), any());
    }

    @Test
    void wizardReceiptRejectsChangedDraftModelActorTenantAndLostPermissions() {
        var draft = meeting("试跑确认");
        var tested = testDraft(draft);
        var request = new AgentCreationDtos.Publish(draft, tested.receipt());
        assertThrows(BusinessException.class, () -> creation.publish(new AgentCreationDtos.Publish(meeting("已改内容"), tested.receipt())));
        assertThrows(BusinessException.class, () -> creation.publish(new AgentCreationDtos.Publish(draft, tested.receipt().substring(0, 40))));
        login(8, 2, QUERY, EDIT, RUN, TRIAL);
        assertThrows(BusinessException.class, () -> creation.publish(request));
        login(7, 2, QUERY, EDIT, RUN);
        assertThrows(AccessDeniedException.class, () -> creation.publish(request));
        login(7, 2, QUERY, EDIT, RUN, TRIAL);
        UserContext.get().setUserId(72L);
        assertThrows(BusinessException.class, () -> creation.publish(request));
        UserContext.get().setUserId(71L);
        model.setApiEndpoint("https://example.invalid/changed");
        assertThrows(BusinessException.class, () -> creation.publish(request));
        assertTrue(configs.listAll().stream().noneMatch(item -> item.getCreationTemplate() != null));
    }

    @Test
    void wizardRejectsScopeEscalationAndUnsupportedModelOrSkillsBeforeCalling() {
        var draft = meeting("试跑");
        login(7, 1, QUERY, EDIT, RUN, TRIAL);
        assertThrows(BusinessException.class, () -> creation.templates());
        assertThrows(BusinessException.class, () -> creation.preview(draft));
        login(7, 2, QUERY, RUN, TRIAL);
        assertThrows(AccessDeniedException.class, () -> creation.templates());
        login(7, 2, QUERY, EDIT);
        var view = creation.preview(draft).getData();
        assertThrows(AccessDeniedException.class, () -> creation.trial(new AgentCreationDtos.TrialRequest(draft, view.fingerprint(), "样例")));
        var custom = new AgentCreationDtos.Draft("blank", "测试", "", "测试", 9L, 3, List.of());
        assertThrows(BusinessException.class, () -> creation.preview(custom));
        login(7, 2, QUERY, EDIT, RUN, TRIAL, "ai:model:query");
        assertEquals("ID", creation.preview(custom).getData().models().getFirst().binding());
        model.setModelType("multimodal");
        assertThrows(BusinessException.class, () -> creation.preview(custom));
        for (var template : List.of("blank", "unknown", "meeting")) {
            assertThrows(BusinessException.class, () -> creation.preview(new AgentCreationDtos.Draft(
                    template, "测试", "", "测试", null, 3, List.of("tenant:private@1"))));
        }
        for (var extra : List.of("allowedTools", "executionMode", "modelBindings", "token", "id", "status")) {
            String raw = json.writeValueAsString(draft).replaceFirst("\\{", "{\"" + extra + "\":\"x\",");
            assertThrows(RuntimeException.class, () -> json.readValue(raw, AgentCreationDtos.Draft.class));
        }
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> creation.preview(draft));
        verifyNoInteractions(llm);
    }

    @Test
    void creationUsesLowEffortOnGlmWithoutChangingTheFinalAgentOrOtherTrials() {
        model.setProvider("glm");
        model.setModelCode("glm-5.3-flash");
        var draft = meeting("快速样例");
        var view = creation.preview(draft).getData();
        assertTrue(view.trialLimits().lowReasoning());
        assertEquals(20, view.trialLimits().timeoutSeconds());
        assertEquals(1024, view.trialLimits().maxTokens());
        assertEquals(2048, view.models().getFirst().maxTokens());
        when(llm.chatForDecision(any(), any(), any(), any(), any())).thenAnswer(inv -> {
            ChatRequest request = inv.getArgument(0);
            AiModelConfig scoped = inv.getArgument(1);
            assertEquals("low", scoped.getReasoningEffort());
            assertEquals(1024, scoped.getMaxTokens());
            assertEquals(1024, request.getMaxTokens());
            assertEquals(Duration.ofSeconds(20), inv.getArgument(4));
            var answer = new ChatResponse();
            answer.setSuccess(true);
            answer.setContent("完整回答");
            // 数值恰好等于上限，但上游未声明截断且正文完整时仍然可以启用。
            answer.setInputTokens(393);
            answer.setOutputTokens(1024);
            return answer;
        });
        var tested = creation.trial(new AgentCreationDtos.TrialRequest(draft, view.fingerprint(), "样例")).getData();
        assertEquals(1024, tested.result().outputTokens());
        var created = creation.publish(new AgentCreationDtos.Publish(draft, tested.receipt())).getData();
        var active = api.get(created.id(), false).getData();
        assertNull(active.trialLimits());
        assertFalse(active.models().getFirst().fastResponse());
        assertEquals(2048, model.getMaxTokens());
        assertNull(model.getReasoningEffort());
        verify(llm).chatForDecision(any(), any(), any(), any(), any());
    }

    @Test
    void creationFailureIncludesOnlyCurrentUsageAndNeverPermitsPublishing() throws Exception {
        model.setMaxTokens(512);
        var draft = meeting("输出限制");
        var view = creation.preview(draft).getData();
        assertFalse(view.trialLimits().lowReasoning());
        assertEquals(512, view.trialLimits().maxTokens());
        var request = new AgentCreationDtos.TrialRequest(draft, view.fingerprint(), "虚构样例");
        var empty = new ChatResponse();
        empty.setSuccess(true);
        empty.setInputTokens(393);
        empty.setOutputTokens(512);
        empty.setContent("  ");
        var partial = new ChatResponse();
        partial.setSuccess(true);
        partial.setContent("不应显示的残缺内容");
        partial.setOutputLimitReached(true);
        partial.setOutputTokens(500);
        var timeout = new ChatResponse();
        timeout.setSuccess(false);
        timeout.setErrorCode("TIMEOUT");
        timeout.setErrorMessage("secret-test-marker");
        when(llm.chatForDecision(any(), any(), any(), any(), eq(Duration.ofSeconds(20))))
                .thenReturn(empty, partial, timeout).thenThrow(new IllegalStateException("secret-test-marker"));
        // 通过实际控制器验证异常映射，防止错误响应丢失用量或将上游内容透传给前端。
        var mvc = MockMvcBuilders.standaloneSetup(creation).build();
        record Expected(int code, String reason, Integer input, Integer output) {}
        for (var expected : List.of(new Expected(422, "EMPTY_OUTPUT", 393, 512),
                new Expected(422, "OUTPUT_LIMIT", null, 500), new Expected(504, "TIMEOUT", null, null),
                new Expected(502, "UPSTREAM_FAILURE", null, null))) {
            var wire = mvc.perform(post("/ai/agent/creation/trial").contentType("application/json")
                            .content(json.writeValueAsBytes(request)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            var body = json.readTree(wire);
            assertEquals(expected.code(), body.path("code").asInt());
            var failure = body.path("data");
            assertEquals(expected.reason(), failure.path("reason").asString());
            assertEquals(view.fingerprint(), failure.path("fingerprint").asString());
            assertEquals(512, failure.path("maxTokens").asInt());
            assertTrue(failure.hasNonNull("durationMs"));
            assertEquals(expected.input(), failure.hasNonNull("inputTokens") ? failure.path("inputTokens").asInt() : null);
            assertEquals(expected.output(), failure.hasNonNull("outputTokens") ? failure.path("outputTokens").asInt() : null);
            for (String forbidden : List.of("receipt", "secret-test-marker", "不应显示的残缺内容", "虚构样例")) {
                assertFalse(body.toString().contains(forbidden));
            }
        }
        assertTrue(configs.listAll().stream().noneMatch(item -> item.getCreationTemplate() != null));
    }

    @Test
    void stalePreviewAndFailedTrialsCannotCreateAgents() {
        var draft = meeting("旧预览");
        var view = creation.preview(draft).getData();
        assertThrows(BusinessException.class, () -> creation.trial(new AgentCreationDtos.TrialRequest(
                meeting("新草稿"), view.fingerprint(), "样例")));
        verifyNoInteractions(llm);
        when(llm.chatForDecision(any(), any(), any(), any(), any())).thenReturn(new ChatResponse());
        assertThrows(BusinessException.class, () -> creation.trial(new AgentCreationDtos.TrialRequest(draft, view.fingerprint(), "样例")));
        assertTrue(configs.listAll().stream().noneMatch(item -> item.getCreationTemplate() != null));
    }

    /** 仅有登录用户时开放的测试工具，严禁试跑进入执行路径。 */
    private static final class CallerTool implements AgentTool {
        @Override public AgentToolDefinition definition() {
            return AgentToolDefinition.assistantLookup("caller", "个人信息", "测试", "当前用户才可用");
        }
        @Override public boolean availableToCaller(ToolExecutionContext caller) { return caller.hasUser(); }
        @Override public Object execute(Map<String, Object> args) { throw new AssertionError("只读试跑不执行工具"); }
    }
}
