package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.utils.UserContext;
import com.forge.common.exception.BusinessException;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.framework.web.config.JacksonConfig;
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.agent.AgentEvents;
import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.ai.agent.TeamTaskPlan;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.SupervisorTeamGraph;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentApprovalPreview;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRunLifecycle;
import com.forge.modules.ai.agent.kernel.AgentRunEventBridge;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.McpAgentTool;
import com.forge.modules.ai.agent.tools.AgentAccessPolicy;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.AssistantToolAccess;
import com.forge.modules.ai.agent.tools.DocumentSearchTool;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.controller.admin.AgentAccessController;
import com.forge.modules.ai.controller.admin.AgentChatApprovalController;
import com.forge.modules.ai.cost.CostScope;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.KnowledgeUpdate;
import com.forge.modules.ai.dto.agent.AgentAccessDtos.ToolUpdate;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.agent.ChatApprovalDtos.Decision;
import com.forge.modules.ai.dto.agent.McpCallDtos.Origin;
import com.forge.modules.ai.dto.agent.McpCallDtos.Phase;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.api.agent.AgentToolOutput;
import com.forge.modules.ai.api.agent.ScopedReadTool;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.request.DocumentQueryRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentCheckpoint;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.entity.AiConversation;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentAccessMapper;
import com.forge.modules.ai.mapper.AiDocumentMapper;
import com.forge.modules.ai.mapper.AiAssistantMapper;
import com.forge.modules.ai.mapper.AiMemoryMapper;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiCostCallMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiConversationMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AgentAccessService;
import com.forge.modules.ai.service.AgentCitationService;
import com.forge.modules.ai.service.AgentToolCatalogService;
import com.forge.modules.ai.service.AiAgentConfigService;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiModelService;
import com.forge.modules.ai.service.DocumentSummarizer;
import com.forge.modules.ai.service.TikaDocumentParser;
import com.forge.modules.ai.service.impl.AiDocumentServiceImpl;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.system.service.SysAttachmentService;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import com.forge.modules.ai.service.AgentChatApprovalService;
import com.forge.modules.ai.service.AgentChatSourceService;
import com.forge.modules.ai.service.AiAgentTeamService;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 真实审批事务、数据库队列及 LangGraph4j 检查点，模拟在不同位置重启。 */
class AgentApprovalRecoveryIntegrationTest {
    private static final long TENANT = 7L;
    private static final long USER = 71L;
    private final JsonMapper json = applicationMapper();
    private final LlmClient llm = mock(LlmClient.class);
    private final AgentTaskActor actor = mock(AgentTaskActor.class);
    private final AtomicInteger toolCalls = new AtomicInteger();
    private final AtomicBoolean failReadOnce = new AtomicBoolean();
    private final AtomicInteger decisions = new AtomicInteger();
    private final AtomicInteger supervisorCalls = new AtomicInteger();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private AiAgentRunMapper runs;
    private AiAgentTodoMapper todos;
    private AiAgentApprovalResumeMapper resumeRows;
    private AiAgentCheckpointMapper checkpoints;
    private AgentApprovalQueue queue;
    private AgentGraphRunner runner;
    private AgentAccessService access;
    private AgentCitationService citations;
    private ToolRegistry tools;
    private AiDocumentMapper documents;
    private final AtomicBoolean canReadDocuments = new AtomicBoolean(true);
    private AiAgentRunServiceImpl inbox;
    private AgentChatApprovalService chatApprovals;
    private AgentChatSourceService sources;
    private final AtomicBoolean mcpTimeout = new AtomicBoolean();
    private AiAgentConfig config;
    private AiAgentTeam team;
    private AiAgentTeamMember member;
    private AiAgentConfigMapper configs;
    private AiAgentTeamMemberMapper members;
    private AiAgentTeamMemberMapper roles;
    private String failingNode;
    private final AtomicBoolean failCheckpointOnce = new AtomicBoolean();

    /** 与正式服务使用相同的步骤归档格式，尤其是文档编号等 Long 字段会被写成字符串。 */
    private static JsonMapper applicationMapper() {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        return builder.build();
    }

    @BeforeEach
    void setup() throws Exception {
        TenantContextHolder.setTenantId(TENANT);
        var user = new UserContext();
        user.setUserId(USER);
        user.setTenantId(TENANT);
        UserContext.set(user);
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("approver", null, "ai:agent:approve", "ai:agent:reject"));
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-memory-h2.sql"), new ClassPathResource("ai-experience-h2.sql"),
                new ClassPathResource("ai-assistant-h2.sql"), new ClassPathResource("ai-cost-h2.sql")).execute(data);
        jdbc = new JdbcTemplate(data);
        var manager = new DataSourceTransactionManager(data);
        transaction = new TransactionTemplate(manager);
        var tenants = new TenantProperties();
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill", "ai_skill_version", "ai_skill_audit"));
        var plugins = new MybatisPlusInterceptor();
        plugins.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugins);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiMemoryMapper.xml"),
                new ClassPathResource("mapper/ai/AiCostCallMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentAccessMapper.xml"),
                new ClassPathResource("mapper/ai/AiAssistantMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentApprovalResumeMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentCheckpointMapper.xml"), new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiSkillVersionMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillVersionMapper.class);
        session.getConfiguration().addMapper(AiSkillGrantMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillBindingMapper.class);
        var platformVersions = session.getMapper(AiSkillVersionMapper.class);
        var tenantCatalog = new TenantSkillCatalog(platformVersions, session.getMapper(AiTenantSkillVersionMapper.class),
                session.getMapper(AiSkillGrantMapper.class), session.getMapper(AiTenantSkillBindingMapper.class), tenants, json);
        for (Class<?> type : List.of(AiAgentRunStepMapper.class, AiAgentTodoMapper.class, AiAgentConfigMapper.class,
                AiDocumentMapper.class, AiAgentTeamMemberMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        configs = session.getMapper(AiAgentConfigMapper.class);
        runs = session.getMapper(AiAgentRunMapper.class);
        todos = session.getMapper(AiAgentTodoMapper.class);
        resumeRows = session.getMapper(AiAgentApprovalResumeMapper.class);
        checkpoints = session.getMapper(AiAgentCheckpointMapper.class);
        var restartableSaver = mock(AiAgentCheckpointMapper.class, delegatesTo(checkpoints));
        doAnswer(inv -> {
            AiAgentCheckpoint checkpoint = inv.getArgument(0);
            if (checkpoint.getNode().equals(failingNode) && failCheckpointOnce.compareAndSet(true, false)) {
                throw new TransientDataAccessResourceException("模拟工具结果写入后服务中断");
            }
            return checkpoints.upsert(checkpoint);
        }).when(restartableSaver).upsert(any());
        // 忽略提交后通知，模拟提交成功后进程立即退出。
        queue = new AgentApprovalQueue(resumeRows, event -> {}, manager);

        var props = new AgentProperties();
        var parser = new DecisionJsonParser(json);
        var module = new AiModuleConfig();
        var schema = mock(TableSchemaInspector.class);
        var columns = mock(TableColumnSchemaCache.class);
        var nativeTools = mock(NativeToolCalling.class);
        var prompts = new PromptBudgeter(props);
        var multimodal = new MultimodalSupport(llm, parser, props, new LocalCaches(), mock(AiMetrics.class));
        var parallel = new ToolParallelExecutor(Runnable::run, Runnable::run, json);
        var conversation = new ConversationalAssistantGraph(llm, json, parser, multimodal, schema, columns, prompts,
                nativeTools, Runnable::run, Runnable::run, parallel, module);
        var teamGraph = new SupervisorTeamGraph(llm, json, parser, multimodal, schema, columns, prompts, nativeTools,
                props, Runnable::run, parallel, module);
        var models = mock(AiModelConfigMapper.class);
        var model = new AiModelConfig();
        model.setId(9L);
        model.setModelName("验收模型");
        model.setModelCode("GLM-4.7-FlashX");
        model.setModelType("text");
        model.setStatus(1);
        when(models.selectById(any())).thenReturn(model);

        config = new AiAgentConfig();
        config.setAgentName("验收助手");
        config.setAgentCode("approval-test");
        config.setGraphKey(ConversationalAssistantGraph.GRAPH_KEY);
        config.setSystemPrompt("专家提示词");
        config.setModelBindings("{\"decision\":{\"modelId\":9}}");
        config.setMaxSteps(6);
        config.setStatus(1);
        configs.insert(config);

        team = new AiAgentTeam();
        team.setId(5L);
        team.setTeamCode("approval-team");
        team.setTeamName("测试团队");
        team.setSupervisorPrompt("你是调度员");
        team.setModelBindings("{\"supervisor\":{\"modelId\":9}}");
        team.setMaxRounds(3);
        team.setStatus(1);
        member = new AiAgentTeamMember();
        member.setTeamId(team.getId());
        member.setAgentId(config.getId());
        member.setMemberRole("只读核验");
        member.setMaxSteps(6);

        var teams = mock(AiAgentTeamMapper.class);
        when(teams.selectById(5L)).thenReturn(team);
        when(teams.selectBatchIds(any())).thenReturn(List.of(team));
        inbox = new AiAgentRunServiceImpl(runs, steps, todos, teams, null, queue, null, tenants, null);
        members = mock(AiAgentTeamMemberMapper.class);
        when(members.selectList(any())).thenReturn(List.of(member));
        roles = session.getMapper(AiAgentTeamMemberMapper.class);
        roles.insert(member);
        var bindings = session.getMapper(AiAgentAccessMapper.class);
        documents = session.getMapper(AiDocumentMapper.class);
        doAnswer(call -> {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("caller", null,
                    "ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject"));
            return null;
        }).when(actor).restore(USER, TENANT);
        var identities = new AssistantToolAccess(actor, tenants);
        var policy = new AgentAccessPolicy(bindings, documents, roles, tenants, identities);
        tools = new ToolRegistry(List.of(new TestTool(), new DocumentSearchTool(documents)), null, identities, policy);
        chatApprovals = new AgentChatApprovalService(inbox, todos,
                new AgentApprovalPreview(checkpoints, configs, teams, members, tools), identities);
        var catalog = new AgentToolCatalogService(tools, new AgentCatalog(List.of(), configs, json),
                mock(AiAgentConfigService.class), json);
        access = new AgentAccessService(tenants, bindings, configs, documents, policy, catalog);
        citations = new AgentCitationService(steps, runs, configs, tools, tenants, json);
        var conversations = mock(AiConversationMapper.class);
        var owned = new AiConversation();
        owned.setUserId(USER);
        when(conversations.selectById(any())).thenReturn(owned);
        var skillCatalog = new AgentSkillCatalog(platformVersions, tenantCatalog);
        var teamService = mock(AiAgentTeamService.class);
        when(teamService.loadEnabledMembers(team.getId())).thenAnswer(ignored -> members.selectList(null));
        sources = new AgentChatSourceService(inbox, runs, steps, configs, teams, teamService, identities, skillCatalog,
                tools, json, checkpoints, session.getMapper(AiCostCallMapper.class), new CostScope(tenants));
        runner = new AgentGraphRunner(new AgentGraphRegistry(List.of(conversation, teamGraph)),
                tools, props, null, configs, runs, steps, todos, restartableSaver,
                models, teams, members, json, conversations, new AiModelResolver(models, module), new AgentRunLifecycle(runs, todos, transaction),
                skillCatalog,
                new MemoryRecall(session.getMapper(AiMemoryMapper.class), actor, tenants, session.getMapper(AiAssistantMapper.class)));
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        UserContext.clear();
        TenantContextHolder.clear();
        if (jdbc != null) jdbc.execute("SHUTDOWN");
    }

    /** 决策阶段意外中断，尚未到达审批节点。即使图以动态中断收流，也不能生成可办理的待办。 */
    @Test
    void interruptedDecisionDoesNotCreateApproval() {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(invocation -> {
            var config = org.bsc.langgraph4j.RunnableConfig.builder().threadId("early-stop").build();
            throw new org.bsc.langgraph4j.GraphInterruptException(config, "决策流提前结束");
        });
        var run = start(false);
        assertEquals(AiAgentRun.STATUS_FAILED, run.getStatus());
        assertNull(pending(run.getId()));
        assertEquals(0, toolCalls.get());
    }

    /** 在真实图和检查点上验证记忆、个人方法不会下发给专家，也不会在批准后复用旧正文或自动换版。 */
    @ParameterizedTest
    @CsvSource({"false,false", "true,false", "false,true", "true,true"})
    void memoryIsRevalidatedAcrossApprovalWithoutLeakingToExperts(boolean teamRun, boolean withMethod) {
        doAnswer(call -> {
            var context = new UserContext();
            context.setUserId(USER);
            context.setTenantId(TENANT);
            UserContext.set(context);
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("caller", null, "ai:agent:run", "ai:memory:use",
                            "ai:assistant:query", "ai:agent:query", "ai:experience:submit"));
            return null;
        }).when(actor).restore(USER, TENANT);
        jdbc.update("INSERT INTO ai_memory_setting(tenant_id,user_id,is_enabled,revision) VALUES(7,71,1,1)");
        jdbc.update("INSERT INTO ai_memory(tenant_id,user_id,scope_type,content,expire_time) "
                + "VALUES(7,71,'PERSONAL','偏好甲',TIMESTAMPADD(DAY,1,CURRENT_TIMESTAMP))");
        stubDecisions(false);
        jdbc.update("""
                INSERT INTO ai_personal_method(id,tenant_id,user_id,run_id,title,description,instructions,fingerprint)
                VALUES(19,7,71,88,'验证','汇总','个人核验步骤','test')
                """);
        var waiting = start(teamRun, withMethod ? new Selection(19L, 0) : null);
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, waiting.getStatus(), waiting.getErrorMsg());
        assertTrue(prompts.getFirst().contains("偏好甲"));
        assertEquals(withMethod, prompts.getFirst().contains("个人核验步骤"));
        if (teamRun) {
            assertFalse(prompts.getLast().contains("偏好甲"));
            assertFalse(prompts.getLast().contains("个人核验步骤"));
        }
        assertFalse(Objects.toString(waiting.getExecutionProfile(), "").contains("个人核验步骤"));
        assertFalse(Objects.toString(waiting.getExecutionProfile(), "").contains("偏好甲"));
        var todo = pending(waiting.getId());
        jdbc.update("UPDATE ai_memory SET content='偏好乙',revision=2 WHERE user_id=71");
        jdbc.update("UPDATE ai_personal_method SET deleted=id WHERE id=19");
        prompts.clear();
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, runs.selectById(waiting.getId()).getStatus());
        assertFalse(prompts.isEmpty());
        assertTrue(prompts.stream().noneMatch(prompt -> prompt.contains("个人核验步骤")));
        assertEquals(withMethod ? 1 : 0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM ai_assistant_method_use WHERE run_id=?", Integer.class, waiting.getId()));
        assertTrue(prompts.stream().noneMatch(prompt -> prompt.contains("偏好甲") || prompt.contains("偏好乙")));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_memory_audit WHERE run_id=?", Integer.class, waiting.getId()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void automaticallyRecoversAndReusesCompletedToolInBothGraphs(boolean teamRun) {
        stubDecisions(false);
        var waiting = start(teamRun);
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, waiting.getStatus(), waiting.getErrorMsg());
        var todo = pending(waiting.getId());
        assertEquals(0, toolCalls.get());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        assertEquals("QUEUED", resumeRows.selectById(todo.getId()).getStatus());
        assertEquals(0, toolCalls.get());

        failingNode = teamRun ? "expert_tools" : ConversationalAssistantGraph.NODE_TOOLS;
        failCheckpointOnce.set(true);
        worker().recover();
        assertEquals(AiAgentRun.STATUS_RUNNING, runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
        assertEquals("RUNNING", resumeRows.selectById(todo.getId()).getStatus());

        expireLease(todo.getId());
        worker().recover();
        worker().recover();
        var finished = runs.selectById(waiting.getId());
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, finished.getStatus(), finished.getErrorMsg());
        assertNotNull(finished.getFinalAnswer());
        assertEquals(1, toolCalls.get());
        assertNull(resumeRows.selectById(todo.getId()));
    }

    /** 初始无技能时也要保持空快照，避免恢复旧审批时套用刚绑定的新方法。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void approvalResumesWithOriginalSkillsEvenAfterRebinding(boolean initiallyBound) {
        stubDecisions(false);
        if (initiallyBound) config.setSkillBindings(List.of("evidence-check@1"));
        var waiting = start(false);
        var todo = pending(waiting.getId());
        assertEquals(0, toolCalls.get());
        jdbc.update("UPDATE ai_agent_config SET skill_bindings = ? WHERE id = ?", "[\"action-list@1\"]", config.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals("SUCCEEDED", runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
        assertEquals(2, prompts.size());
        for (var prompt : prompts) {
            assertEquals(initiallyBound, prompt.contains("【证据核对】"));
            assertFalse(prompt.contains("【行动清单】"));
        }
    }

    @Test
    void platformSkillStaysPinnedWhenDisabledBetweenApprovalAndRecovery() {
        stubDecisions(false);
        var hash = AgentSkillCatalog.fingerprint("review-flow", "核验步骤", "核对", "保持证据原始顺序");
        jdbc.update("INSERT INTO ai_skill_version (skill_code,skill_name,description,instructions,content_hash,"
                + "skill_ref,version_no,state,author_id,reviewer_id) VALUES ('review-flow','核验步骤','核对',"
                + "'保持证据原始顺序',?,'review-flow@1',1,'ACTIVE',1,2)", hash);
        config.setSkillBindings(List.of("review-flow@1", "evidence-check@1"));
        var waiting = start(false);
        var todo = pending(waiting.getId());
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, waiting.getStatus());
        jdbc.update("UPDATE ai_skill_version SET state = 'DISABLED' WHERE skill_ref = 'review-flow@1'");
        assertThrows(BusinessException.class, () -> start(false));
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
        assertEquals(2, prompts.size());
        assertTrue(prompts.stream().allMatch(text -> text.contains("保持证据原始顺序")
                && text.indexOf("核验步骤") < text.indexOf("【证据核对】")));
    }

    @Test
    void approvalWithMismatchedSkillDigestStopsBeforeCallingTheTool() {
        stubDecisions(false);
        config.setSkillBindings(List.of("evidence-check@1"));
        var waiting = start(false);
        var todo = pending(waiting.getId());
        jdbc.update("UPDATE ai_agent_run SET execution_profile = ? WHERE id = ?",
                "{\"skills\":[{\"ref\":\"evidence-check@1\",\"sha256\":\"changed\"}]}", waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_FAILED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(0, toolCalls.get());
        assertEquals(1, decisions.get());
    }

    @Test
    void supervisorAndExpertUseOnlyTheirOwnSnapshotsDuringApprovalRecovery() {
        stubDecisions(false);
        jdbc.update("INSERT INTO ai_tenant_skill_binding (tenant_id, team_id, agent_id, bindings) VALUES "
                + "(?,5,0,?),(?,5,?,?),(?,0,?,?)", TENANT, "[\"builtin:action-list@1\"]",
                TENANT, config.getId(), "[\"builtin:evidence-check@1\"]", TENANT, config.getId(), "[\"builtin:incident-analysis@1\"]");
        var waiting = start(true);
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, waiting.getStatus());
        assertEquals(2, json.readTree(waiting.getExecutionProfile()).path("teamSkills").size());
        assertFalse(waiting.getExecutionProfile().contains("证据核对"));
        var todo = pending(waiting.getId());
        jdbc.update("UPDATE ai_tenant_skill_binding SET bindings=? WHERE team_id=5", "[\"builtin:incident-analysis@1\"]");
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
        assertTrue(prompts.size() >= 4);
        for (String prompt : prompts) {
            boolean supervisor = prompt.contains("团队专家清单");
            assertEquals(supervisor, prompt.contains("【行动清单】"));
            assertEquals(!supervisor, prompt.contains("【证据核对】"));
            assertFalse(prompt.contains("【异常归因】"));
        }
    }

    @Test
    void revokedTenantGrantStopsRecoveryBeforeTheApprovedTool() {
        stubDecisions(false);
        var hash = AgentSkillCatalog.fingerprint("tenant-flow", "验证权限", "核对", "先查证");
        jdbc.update("INSERT INTO ai_skill_version (skill_code,skill_name,description,instructions,content_hash,"
                + "skill_ref,version_no,state,author_id,reviewer_id) VALUES ('tenant-flow','验证权限','核对',"
                + "'先查证',?,'tenant-flow@1',1,'ACTIVE',1,2)", hash);
        jdbc.update("INSERT INTO ai_skill_grant(tenant_id,skill_ref,granted) VALUES (?,'tenant-flow@1',1)", TENANT);
        jdbc.update("INSERT INTO ai_tenant_skill_binding(tenant_id,team_id,agent_id,bindings) VALUES (?,0,?,?)",
                TENANT, config.getId(), "[\"platform:tenant-flow@1\"]");
        config.setSkillBindings(List.of("action-list@1"));
        var waiting = start(false);
        assertTrue(prompts.getFirst().contains("【验证权限】"));
        assertFalse(prompts.getFirst().contains("【行动清单】"));
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        jdbc.update("UPDATE ai_skill_grant SET granted=0 WHERE tenant_id=?", TENANT);
        worker().recover();
        assertEquals(AiAgentRun.STATUS_FAILED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(0, toolCalls.get());
        assertThrows(BusinessException.class, () -> start(false));
    }

    @Test
    void teamDoesNotInheritSkillsFromStandaloneConfiguration() {
        stubDecisions(false);
        jdbc.update("UPDATE ai_agent_config SET skill_bindings = ? WHERE id = ?", "[\"action-list@1\"]", config.getId());
        var waiting = start(true);
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, waiting.getStatus());
        assertNull(waiting.getExecutionProfile());
        assertTrue(prompts.size() >= 2);
        assertTrue(prompts.stream().noneMatch(prompt -> prompt.contains("【行动清单】")));
    }

    @Test
    void failedFirstTodoInsertRollsBackAndAbandonedRunIsClosed() {
        var running = new AiAgentRun();
        running.setUserId(USER);
        running.setTenantId(TENANT);
        running.setStatus(AiAgentRun.STATUS_RUNNING);
        runs.insert(running);
        var todo = new AiAgentTodo();
        todo.setRunId(running.getId());
        todo.setStatus(AiAgentTodo.STATUS_PENDING);
        // 待办缺少必填标题，写入失败时应撤销同事务的运行状态更新。
        var lifecycle = new AgentRunLifecycle(runs, todos, transaction);
        assertThrows(DataAccessException.class, () -> lifecycle.pause(running, todo));
        assertEquals(AiAgentRun.STATUS_RUNNING, runs.selectById(running.getId()).getStatus());
        assertNull(pending(running.getId()));

        todo.setTitle("旧版留下的未完成待办");
        todos.insert(todo);
        jdbc.update("UPDATE ai_agent_run SET update_time = TIMESTAMPADD(MINUTE, -3, CURRENT_TIMESTAMP) WHERE id = ?", running.getId());
        lifecycle.closeAbandoned();
        assertEquals(AiAgentRun.STATUS_FAILED, runs.selectById(running.getId()).getStatus());
        assertEquals("UNCERTAIN", inbox.getRun(running.getId()).getChatIssue());
        assertEquals(AiAgentTodo.STATUS_REJECTED, todos.selectById(todo.getId()).getStatus());
    }

    @Test
    void abandonedSweepLeavesQueuedApprovalsForTheirOwnWorker() {
        stubDecisions(false);
        var waiting = start(false);
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        jdbc.update("UPDATE ai_agent_run SET update_time = TIMESTAMPADD(MINUTE, -3, CURRENT_TIMESTAMP) WHERE id = ?", waiting.getId());
        new AgentRunLifecycle(runs, todos, transaction).closeAbandoned();
        assertEquals(AiAgentRun.STATUS_RUNNING, runs.selectById(waiting.getId()).getStatus());
        assertNotNull(resumeRows.selectById(todo.getId()));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
    }

    @Test
    void aLaterExpertApprovalDoesNotInheritTheFirstDecision() {
        stubDecisions(true);
        var waiting = start(true);
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(pending(waiting.getId()).getId(), true, "通过一轮"));
        worker().recover();
        var next = runs.selectById(waiting.getId());
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, next.getStatus(), next.getErrorMsg());
        assertNull(next.getEndTime());
        assertEquals(1, toolCalls.get());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(pending(waiting.getId()).getId(), false, "不批准第二轮"));
        worker().recover();
        assertEquals(AiAgentRun.STATUS_SUCCEEDED, runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, toolCalls.get());
    }

    @Test
    void aSecondWorkerCannotClaimUntilExpiryAndTheOldWorkerCannotWrite() {
        stubDecisions(false);
        var waiting = start(false);
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        var first = queue.claim(todo.getId(), TENANT);
        assertNotNull(first);
        assertNull(queue.claim(todo.getId(), TENANT));

        expireLease(todo.getId());
        var second = queue.claim(todo.getId(), TENANT);
        assertNotNull(second);
        first.heartbeat();
        var heartbeatSql = "SELECT COUNT(*) FROM ai_agent_run WHERE id=? AND heartbeat_time IS NOT NULL";
        assertEquals(0, jdbc.queryForObject(heartbeatSql, Integer.class, waiting.getId()));
        second.heartbeat();
        assertEquals(1, jdbc.queryForObject(heartbeatSql, Integer.class, waiting.getId()));
        assertThrows(AgentApprovalQueue.LeaseLost.class, () -> first.guard(() -> "不应执行"));
        assertEquals("接手成功", second.guard(() -> "接手成功"));
    }

    @Test
    void rollsBackTheQueueWithTheDecisionAndDoesNotReplayAnUncertainTool() {
        stubDecisions(false);
        var waiting = start(false);
        var todo = pending(waiting.getId());
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(ignored -> {
            inbox.handleTodo(todo.getId(), true, "回滚");
            throw new IllegalStateException("模拟审批回滚");
        }));
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(AiAgentTodo.STATUS_PENDING, todos.selectById(todo.getId()).getStatus());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));

        jdbc.update("""
                INSERT INTO ai_agent_checkpoint(run_id, thread_id, checkpoint_id, node, tenant_id)
                VALUES(?, ?, '1-0', 'STARTED', ?)
                """, waiting.getId(), "run-" + waiting.getId() + "-tool-receipt", TENANT);
        worker().recover();
        var failed = runs.selectById(waiting.getId());
        assertEquals(AiAgentRun.STATUS_FAILED, failed.getStatus());
        assertTrue(failed.getErrorMsg().contains("无法确认"));
        assertEquals("UNCERTAIN", failed.getFailureCode());
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(0, toolCalls.get());
    }

    /** 停用会话 Agent 或团队后，已批准的工具也不能从恢复队列发出。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disabledAgentOrTeamStopsAnAlreadyApprovedResume(boolean teamRun) {
        stubDecisions(false);
        var waiting = start(teamRun);
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        if (teamRun) team.setStatus(0);
        else jdbc.update("UPDATE ai_agent_config SET status = 0 WHERE id = ?", config.getId());
        worker().recover();
        var failed = runs.selectById(waiting.getId());
        assertEquals(AiAgentRun.STATUS_FAILED, failed.getStatus());
        assertTrue(failed.getErrorMsg().contains("已停用"));
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(0, toolCalls.get());
    }

    /** 审批人的决定不能替代发起人的现行权限。 */
    @Test
    void revokedRequesterPermissionStopsApprovedResume() {
        stubDecisions(false);
        var waiting = start(false);
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        doThrow(new BusinessException(403, "发起人已无 Agent 执行权限")).when(actor).restore(USER, TENANT, "ai:agent:run");
        worker().recover();
        assertEquals(AiAgentRun.STATUS_FAILED, runs.selectById(waiting.getId()).getStatus());
        assertTrue(runs.selectById(waiting.getId()).getErrorMsg().contains("执行权限"));
        assertEquals("ACCESS_DENIED", inbox.getRun(waiting.getId()).getChatIssue());
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(0, toolCalls.get());
    }

    /** 租户拦截器、当前用户和文档可见状态必须同时生效。测试只使用合成资料。 */
    private void seedKnowledge() {
        jdbc.update("""
                INSERT INTO ai_document(id,tenant_id,user_id,file_name,content,status,deleted) VALUES
                (1,7,71,'准则.md','样本证据仅供核验',1,0),(2,7,72,'他人.md','样本证据不能泄露',1,0),
                (3,8,71,'其他租户.md','样本证据不能跨租户',1,0),(4,7,71,'解析中.md','样本证据未完成',0,0),
                (5,7,71,'已删除.md','样本证据已删除',1,1),(6,7,71,'未绑定.md','样本证据未授权',1,0)
                """);
        authorizeDocuments();
    }

    private void authorizeDocuments() {
        doAnswer(call -> {
            String[] permissions = canReadDocuments.get()
                    ? new String[]{"ai:agent:run", "ai:document:query", "ai:agent:knowledge"}
                    : new String[]{"ai:agent:run", "ai:agent:knowledge"};
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("caller", null, permissions));
            return null;
        }).when(actor).restore(USER, TENANT);
    }

    /** 通过真实解析服务落库，避免用手工写入的状态值掩盖文档管理和知识库的差异。 */
    @Test
    void uploadedDocumentIsSearchableOnlyAfterSuccessfulParsing() {
        authorizeDocuments();
        var attachments = mock(SysAttachmentService.class);
        var service = new AiDocumentServiceImpl(new TikaDocumentParser(), mock(DocumentSummarizer.class),
                mock(AiModelResolver.class), documents, attachments, mock(AiModelService.class));
        var file = new MockMultipartFile("file", "upload.txt", "text/plain",
                "FORGE_SAMPLE_TEXT".getBytes(StandardCharsets.UTF_8));
        var empty = new MockMultipartFile("file", "empty.txt", "text/plain", " \n".getBytes(StandardCharsets.UTF_8));
        when(attachments.upload(file, AttachmentBizTypes.AI_DOCUMENT, null)).thenReturn(attachment(91L, file));
        when(attachments.upload(empty, AttachmentBizTypes.AI_DOCUMENT, null)).thenReturn(attachment(92L, empty));

        var parsed = transaction.execute(status -> service.parseDocumentFile(null, file));
        var failed = transaction.execute(status -> service.parseDocumentFile(null, empty));
        assertEquals(1, parsed.getStatus());
        assertEquals(2, failed.getStatus());
        assertEquals(2, service.pageDocument(new DocumentQueryRequest()).getRecords().size());

        long id = config.getId();
        assertEquals(List.of(parsed.getId()), access.search(id, "").stream().map(doc -> doc.id()).toList());
        assertEquals(parsed.getId(), access.search(id, "upload").getFirst().id());
        assertTrue(access.search(id, "empty").isEmpty());
        assertThrows(BusinessException.class,
                () -> access.updateKnowledge(id, new KnowledgeUpdate(0, List.of(failed.getId()))));
        transaction.executeWithoutResult(status ->
                access.updateKnowledge(id, new KnowledgeUpdate(0, List.of(parsed.getId()))));

        stubSearch("FORGE_SAMPLE_TEXT", false);
        var run = start(false);
        assertEquals("SUCCEEDED", run.getStatus(), run.getErrorMsg());
        var step = jdbc.queryForObject("SELECT id FROM ai_agent_run_step WHERE run_id=? AND tool_name='document_search'",
                Long.class, run.getId());
        assertEquals("FORGE_SAMPLE_TEXT", citations.get(id, step, 0).snippet());
    }

    private AttachmentResponse attachment(long id, MockMultipartFile file) {
        var attachment = new AttachmentResponse();
        attachment.setId(id);
        attachment.setOriginalName(file.getOriginalFilename());
        return attachment;
    }

    @Test
    void tenantAndKnowledgeUpdatesHaveIndependentPermissionsAndRevisions() {
        seedKnowledge();
        long id = config.getId();
        var proxy = new ProxyFactory(new AgentAccessController(access, citations));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var api = (AgentAccessController) proxy.getProxy();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", null,
                "ai:agent:query", "ai:agent:knowledge", "ai:document:query"));
        assertThrows(AccessDeniedException.class, () -> api.updateTools(id, new ToolUpdate(0, List.of())));
        assertEquals(2, api.search(id, "").getData().size());
        for (long forbidden = 2; forbidden <= 5; forbidden++) {
            var request = new KnowledgeUpdate(0, List.of(1L, forbidden));
            assertEquals(404, assertThrows(BusinessException.class, () -> api.updateKnowledge(id, request)).getCode());
        }
        var bind = new KnowledgeUpdate(0, List.of(1L));
        transaction.executeWithoutResult(status -> api.updateKnowledge(id, bind));
        assertEquals(409, assertThrows(BusinessException.class, () -> api.updateKnowledge(id, bind)).getCode());
        assertEquals(1, api.knowledge(id).getData().documents().size());
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null,
                "ai:agent:query", "ai:agent:tools"));
        assertThrows(AccessDeniedException.class, () -> api.knowledge(id));
        assertThrows(BusinessException.class, () -> api.updateTools(id, new ToolUpdate(0, List.of("unknown"))));
        assertThrows(BusinessException.class, () -> api.updateTools(id, new ToolUpdate(0, List.of("approval_read", "approval_read"))));
        assertTrue(api.tools(id).getData().candidates().stream().anyMatch(t -> t.risk() == AgentToolDefinition.Risk.HIGH));
        api.updateTools(id, new ToolUpdate(0, List.of()));
        assertEquals(409, assertThrows(BusinessException.class, () -> api.updateTools(id, new ToolUpdate(0, List.of()))).getCode());
        assertTrue(api.tools(id).getData().codes().isEmpty());
        assertFalse(access.knowledge(id).toolsEnabled());
        assertEquals(1, access.knowledge(id).revision());
        TenantContextHolder.setTenantId(8L);
        assertThrows(BusinessException.class, () -> api.tools(id));
        UserContext.get().setTenantId(8L);
        assertEquals(0, api.tools(id).getData().revision());
        assertTrue(access.knowledge(id).documents().isEmpty());
    }

    @Test
    void currentToolDirectoryCannotBypassRevocationOrExpandAnExistingRun() {
        seedKnowledge();
        long id = config.getId();
        var caller = ToolExecutionContext.of(USER, TENANT);
        var candidates = tools.legacyRun(caller);
        assertFalse(candidates.forAgent(id, null, caller).isAllowed("document_search", null));
        access.updateKnowledge(id, new KnowledgeUpdate(0, List.of(1L)));
        var bound = candidates.forAgent(id, null, caller);
        assertEquals(1, bound.documentCount());
        assertFalse(tools.legacyRun(ToolExecutionContext.UNRESTRICTED)
                .forAgent(id, null, ToolExecutionContext.UNRESTRICTED).isAllowed("document_search", null));
        var args = Map.<String, Object>of("keyword", "样本", "userId", 72, "documentIds", List.of(2, 3, 6));
        var result = (DocumentSearchTool.SearchResult) bound.execute("document_search", args, caller);
        assertEquals(List.of(1L), result.citations().stream().map(DocumentSearchTool.Citation::documentId).toList());
        canReadDocuments.set(false);
        assertThrows(BusinessException.class, () -> bound.execute("document_search", args, caller));
        assertFalse(candidates.forAgent(id, null, caller).isAllowed("document_search", null));
        canReadDocuments.set(true);
        access.updateKnowledge(id, new KnowledgeUpdate(1, List.of(6L)));
        assertThrows(BusinessException.class, () -> bound.execute("document_search", args, caller));
        access.updateTools(id, new ToolUpdate(0, List.of("document_search")));
        assertThrows(BusinessException.class, () -> bound.execute("approval_read", Map.of(), caller));
        assertEquals(0, toolCalls.get());
        jdbc.update("UPDATE ai_agent_team_member SET allowed_tools=? WHERE team_id=5", "{\"mode\":\"NONE\"}");
        assertTrue(candidates.forAgent(id, 5L, caller).availableTools(null).isEmpty());
        jdbc.update("UPDATE ai_agent_team_member SET allowed_tools='[]' WHERE team_id=5");
        assertEquals(1, candidates.forAgent(id, 5L, caller).availableTools(null).size());
        jdbc.update("UPDATE ai_document SET deleted=1 WHERE id=6");
        assertEquals(1, access.knowledge(id).unavailable());
        assertFalse(candidates.forAgent(id, 5L, caller).isAllowed("document_search", null));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void documentEvidenceIsResolvedAtDecisionAndOnOpeningTheCitation(boolean teamRun) {
        seedKnowledge();
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        stubSearch("证据", false);
        var run = start(teamRun);
        assertEquals("SUCCEEDED", run.getStatus(), run.getErrorMsg());
        assertTrue(prompts.stream().anyMatch(text -> text.contains("仅供核验") && text.contains("[D1:content:3-4]")));
        assertTrue(prompts.stream().noneMatch(text -> text.contains("不能泄露") || text.contains("未授权.md")));
        assertTrue(run.getFinalAnswer().contains("[D1:content:3-4]"));
        assertFalse(run.getFinalAnswer().contains("[D6:content:3-4]"));
        var step = jdbc.queryForMap("SELECT id,step_output FROM ai_agent_run_step WHERE run_id=? AND tool_name='document_search'", run.getId());
        String audit = step.get("step_output").toString();
        assertTrue(audit.contains("RESTRICTED") && audit.contains("[D1:content:3-4]"));
        assertFalse(audit.contains("仅供核验"));
        long stepId = ((Number) step.get("id")).longValue();
        assertEquals("样本证据仅供核验", citations.get(config.getId(), stepId, 0).snippet());
        assertThrows(BusinessException.class, () -> citations.get(config.getId(), stepId, 5));
        UserContext.get().setUserId(72L);
        assertThrows(BusinessException.class, () -> citations.get(config.getId(), stepId, 0));
        UserContext.get().setUserId(USER);
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(1, List.of()));
        assertEquals(404, assertThrows(BusinessException.class, () -> citations.get(config.getId(), stepId, 0)).getCode());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void noHitOverridesUnsubstantiatedAnswer(boolean teamRun) {
        seedKnowledge();
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        stubSearch("无匹配", false);
        var run = start(teamRun);
        assertEquals(DocumentSearchTool.MISSING, run.getFinalAnswer());
        assertTrue(prompts.getLast().contains(DocumentSearchTool.MISSING));
    }

    @Test
    void revokedKnowledgeIsNeverReplayedFromApprovalCheckpoint() {
        seedKnowledge();
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        stubSearch("证据", true);
        var run = start(false);
        assertEquals(AiAgentRun.STATUS_WAITING_APPROVAL, run.getStatus());
        assertTrue(prompts.getLast().contains("仅供核验"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_checkpoint WHERE run_id=? AND state LIKE '%仅供核验%'",
                Integer.class, run.getId()));
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(1, List.of()));
        var todo = pending(run.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(1, toolCalls.get());
        assertFalse(prompts.getLast().contains("仅供核验"));
        assertTrue(prompts.getLast().contains(DocumentSearchTool.MISSING));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readPolicyCanRequireApprovalForStandaloneAndTeamWithoutChangingToolRisk(boolean teamRun) {
        seedKnowledge();
        long agent = config.getId();
        access.updateKnowledge(agent, new KnowledgeUpdate(0, List.of(1L)));
        var selected = List.of("document_search");
        var modes = Map.of("document_search", "ALWAYS");
        access.updateTools(agent, new ToolUpdate(0, selected, modes));
        access.updateTools(agent, new ToolUpdate(1, selected));
        assertEquals(modes, access.tools(agent).approvals());
        assertThrows(BusinessException.class, () -> access.updateTools(agent, new ToolUpdate(2, selected, Map.of())));
        assertThrows(BusinessException.class, () -> access.updateTools(agent,
                new ToolUpdate(2, List.of("approval_read"), Map.of("approval_read", "NONE"))));
        stubSearch("证据", false);
        var run = start(teamRun);
        assertEquals("WAITING_APPROVAL", run.getStatus());
        var todo = pending(run.getId());
        assertNull(todo.getApprovalScope());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "批准单次检索"));
        worker().recover();
        assertEquals("SUCCEEDED", runs.selectById(run.getId()).getStatus());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE run_id=? "
                + "AND tool_name='document_search' AND status='SUCCESS'", Integer.class, run.getId()));
    }

    /** 复用生产审批图和恢复队列，仅模拟 MCP 外呼与模型两个边界。 */
    private String configureMcp(boolean github, String policyMode) {
        return configureMcp(github, policyMode, false);
    }

    private String configureMcp(boolean github, String policyMode, boolean publicReadEnabled) {
        String code = "mcp_list_issues_12ab";
        var provider = mock(McpAgentTool.Provider.class);
        var tool = mock(McpAgentTool.class);
        when(tool.name()).thenReturn(code);
        when(tool.repositoryScoped()).thenReturn(github);
        when(tool.publicReadEnabled()).thenReturn(publicReadEnabled);
        when(tool.definition()).thenReturn(new AgentToolDefinition(code, "GITHUB · Issue 列表 · octocat/Hello-World",
                "MCP", AgentToolDefinition.Scope.CONVERSATION, Effect.READ, true, "只读查询", AgentToolDefinition.objectSchema(Map.of())));
        when(tool.highRisk()).thenReturn(true);
        when(tool.effect()).thenReturn(Effect.READ);
        when(tool.displayTitle()).thenReturn("Issue 列表");
        when(tool.serviceCode()).thenReturn("GITHUB");
        when(tool.adapterId()).thenReturn(github ? "github" : "generic");
        when(tool.read(any(), any(Origin.class), any(), any())).thenAnswer(inv -> {
            // 审批恢复也必须保留本轮真实运行编号，不复用前一轮的调用来源。
            Origin origin = inv.getArgument(1);
            assertNotNull(origin.runId());
            assertNotNull(runs.selectById(origin.runId()));
            inv.<Runnable>getArgument(2).run();
            var progress = inv.<Consumer<Phase>>getArgument(3);
            if (progress != null) {
                progress.accept(Phase.INIT);
                progress.accept(Phase.CALL);
            }
            toolCalls.incrementAndGet();
            if (mcpTimeout.get()) throw new BusinessException(504, "模拟内部超时细节");
            return new AgentToolOutput(Map.of("ref", "test-ref"), null, "已查询");
        });
        when(tool.evidence(any())).thenReturn("合成外部正文");
        when(provider.current()).thenReturn(List.of(tool));
        tools.setMcpProvider(provider);
        doAnswer(call -> {
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("caller", null, "ai:agent:run", "ai:mcp:invoke",
                            "ai:agent:query", "ai:agent:approve", "ai:agent:reject"));
            return null;
        }).when(actor).restore(USER, TENANT);
        var policy = access.tools(config.getId());
        assertTrue(policy.candidates().stream().anyMatch(candidate -> candidate.code().equals(code)));
        assertFalse(policy.codes().contains(code));
        access.updateTools(config.getId(), new ToolUpdate(0, List.of(code),
                policyMode == null ? null : Map.of(code, policyMode)));
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            decisions.incrementAndGet();
            return response("""
                    {"action":"tool","calls":[{"tool":"mcp_list_issues_12ab","args":{}}]}
                    """);
        });
        when(llm.streamFrames(any(), any())).thenAnswer(inv -> {
            prompts.add(inv.<ChatRequest>getArgument(0).getContent());
            return Flux.just(StreamFrame.content("核验完成"), StreamFrame.done(31L, 7L));
        });
        return code;
    }

    private AiAgentRun chat(long conversation) {
        return runner.runStream(config, conversation, USER, "CONVERSATION", "检查记录", null, event -> {});
    }

    /** 审批与图执行分属不同事务。相同请求重复到达时，只能恢复原运行一次。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void chatDecisionUsesOriginalQueueAndHistory(boolean teamRun) {
        stubDecisions(false);
        Long id = start(teamRun).getId();
        var todo = pending(id);
        var card = chatApprovals.review(id);
        assertTrue(card.canApprove() && card.canReject(), card.toString());
        assertEquals(todo.getId().toString(), card.todo().todoId());
        assertEquals("审批后读取", card.calls().getFirst().title());
        assertEquals(teamRun ? "验收助手" : null, card.calls().getFirst().expert());
        assertEquals(card.todo(), inbox.getRun(id).getChatApproval());
        var decision = new Decision(todo.getId(), card.version(), true, "确认本次读取");
        transaction.executeWithoutResult(tx -> assertEquals("APPROVED", chatApprovals.decide(id, decision).status()));
        assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(tx -> chatApprovals.decide(id, decision)));
        assertEquals("QUEUED", resumeRows.selectById(todo.getId()).getStatus());
        assertEquals("确认本次读取", todos.selectById(todo.getId()).getHandleComment());
        assertEquals(0, toolCalls.get());
        worker().recover();
        worker().recover();
        assertEquals(1, toolCalls.get());
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus());
        assertEquals("APPROVED", inbox.getRun(id).getChatApproval().status());
        assertTrue(chatApprovals.review(id).calls().isEmpty());
    }

    /** 同一服务重新授权或变更白名单后旧预览失效。驳回没有工具副作用，且不被运行成功覆盖。 */
    @Test
    void chatFirstScopeAndRevocationAreRechecked() {
        String code = configureMcp(true, "FIRST");
        Long id = chat(188L).getId();
        var card = chatApprovals.review(id);
        assertTrue(card.firstApproval() && card.canApprove(), card.toString());
        assertTrue(card.calls().getFirst().title().contains("octocat/Hello-World"));
        assertTrue(card.calls().getFirst().external());
        assertFalse(card.toString().contains(code));
        var todo = pending(id);
        access.updateTools(config.getId(), new ToolUpdate(1, List.of()));
        var stale = new Decision(todo.getId(), card.version(), true, null);
        assertEquals(409, assertThrows(BusinessException.class,
                () -> transaction.executeWithoutResult(tx -> chatApprovals.decide(id, stale))).getCode());
        assertNotNull(pending(id));
        assertNull(resumeRows.selectById(todo.getId()));
        var revoked = chatApprovals.review(id);
        assertFalse(revoked.canApprove());
        assertTrue(revoked.unavailable() && revoked.calls().isEmpty() && revoked.canReject());
        transaction.executeWithoutResult(tx -> chatApprovals.decide(id, new Decision(todo.getId(), revoked.version(), false, null)));
        worker().recover();
        assertEquals(0, toolCalls.get());
        assertEquals("REJECTED", inbox.getRun(id).getChatApproval().status());
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus());
    }

    /** 通用权限、原始归属、候选人待办和待办版本互相独立，不能通过替换路径或请求体越权。 */
    @Test
    void chatApprovalRequiresOwnerActionAndCurrentTodo() {
        stubDecisions(false);
        Long id = start(false).getId();
        var todo = pending(id);
        var card = chatApprovals.review(id);
        var decision = new Decision(todo.getId(), card.version(), true, null);
        for (var invalid : List.of(new Decision(todo.getId() + 1, card.version(), true, null),
                new Decision(todo.getId(), "0".repeat(64), true, null))) {
            assertEquals(409, assertThrows(BusinessException.class,
                    () -> transaction.executeWithoutResult(tx -> chatApprovals.decide(id, invalid))).getCode());
        }
        var security = SecurityContextHolder.getContext();
        security.setAuthentication(new TestingAuthenticationToken("caller", null, "ai:agent:query"));
        var hidden = chatApprovals.review(id);
        assertTrue(hidden.calls().isEmpty() && !hidden.canApprove() && !hidden.canReject());
        assertNull(hidden.version());
        security.setAuthentication(new TestingAuthenticationToken("caller", null, "ai:agent:query", "ai:agent:reject"));
        assertTrue(chatApprovals.review(id).canReject());
        assertFalse(chatApprovals.review(id).canApprove());
        assertEquals(403, assertThrows(BusinessException.class, () -> chatApprovals.decide(id, decision)).getCode());
        security.setAuthentication(new TestingAuthenticationToken("caller", null, "ai:agent:query", "ai:agent:approve"));
        assertFalse(chatApprovals.review(id).canReject());
        UserContext.get().setUserId(USER + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> chatApprovals.review(id)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> chatApprovals.decide(id, decision)).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> chatApprovals.review(id)).getCode());
        TenantContextHolder.setTenantId(TENANT);
        jdbc.update("UPDATE ai_agent_todo SET approver_ids='[71]' WHERE id=?", todo.getId());
        assertEquals(404, assertThrows(BusinessException.class, () -> chatApprovals.decide(id, decision)).getCode());
        assertNotNull(pending(id));
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(0, toolCalls.get());
    }

    /** 两项上游任务、一个无关成员、一个须审批的接收方。前置编号只能来自同一团队的配置。 */
    private void structuredTeam() {
        var upstream = new AiAgentTeamMember();
        var sibling = new AiAgentTeamMember();
        for (var role : List.of(upstream, sibling)) {
            String name = role == upstream ? "upstream" : "sibling";
            var agent = new AiAgentConfig();
            agent.setAgentCode(name);
            agent.setAgentName(name);
            agent.setGraphKey(config.getGraphKey());
            agent.setSystemPrompt(name + " 专家提示词");
            agent.setModelBindings(config.getModelBindings());
            agent.setStatus(1);
            configs.insert(agent);
            role.setTeamId(team.getId());
            role.setAgentId(agent.getId());
            role.setMemberRole(name + " 职责");
            roles.insert(role);
        }
        when(members.selectList(any())).thenReturn(List.of(member, sibling, upstream));
        team.setTaskPlan(AgentJson.write(new TeamTaskPlan(List.of(
                new TeamTaskRule(upstream.getAgentId(), "统计数量", List.of()),
                new TeamTaskRule(sibling.getAgentId(), "核实口径", List.of()),
                new TeamTaskRule(config.getId(), "分级建议", List.of(upstream.getAgentId()))))));
        when(llm.streamFrames(any(), any())).thenAnswer(inv -> {
            prompts.add(inv.<ChatRequest>getArgument(0).getContent());
            return Flux.just(StreamFrame.content("已综合"), StreamFrame.done(21L, 4L));
        });
    }

    /** 真实团队图和文档授权。#1 依赖 #2 的检索，#3 独立。模拟总结分两帧返回，第一帧不能直接透传。 */
    private AiAgentRun runSynthesis(List<AgentEvents.AgentEvent> events, boolean changeDuringSummary) {
        structuredTeam();
        seedKnowledge();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:knowledge", "ai:document:query");
        long upstream = TeamTaskPlan.read(team).rules().getFirst().agentId();
        access.updateKnowledge(upstream, new KnowledgeUpdate(0, List.of(1L)));
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        var searches = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1 ? response("""
                    {"action":"dispatch","calls":[{"agent":"approval-test","task":"分析"},
                    {"agent":"upstream","task":"内部任务"},{"agent":"sibling","task":"对照"}]}
                    """) : response("{\"action\":\"final\",\"answer\":\"请总结\"}");
            if (text.startsWith("upstream")) return response(searches.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"document_search\",\"args\":{\"keyword\":\"证据\"}}]}"
                    : "{\"action\":\"final\",\"answer\":\"原始检索结论\"}");
            if (text.startsWith("sibling")) return response("{\"action\":\"final\",\"answer\":\"独立口径\"}");
            return response("{\"action\":\"final\",\"answer\":\"接收方已分析\"}");
        });
        doAnswer(inv -> {
            prompts.add(inv.<ChatRequest>getArgument(0).getContent());
            if (changeDuringSummary) jdbc.update("UPDATE ai_document SET content='已修改' WHERE id=1");
            return Flux.just(StreamFrame.content("{\"conclusions\":["), StreamFrame.content("""
                    {"text":"需优先处理","sources":["1.1"]},{"text":"独立建议","sources":["1.3"]}],
                    "conflicts":[{"text":"统计口径不同","sources":["1.2","1.3"]}]}
                    """), StreamFrame.done(66L, 20L));
        }).when(llm).streamFrames(any(), any());
        return runner.runTeamStream(team, null, USER, "CONVERSATION", "检查记录", null, events::add, null);
    }

    @Test
    void synthesisLinksRealDeliveriesAndRechecksEachReaderOnReopen() {
        var events = new CopyOnWriteArrayList<AgentEvents.AgentEvent>();
        var run = runSynthesis(events, false);
        assertEquals("SUCCEEDED", run.getStatus(), run.getErrorMsg());
        assertTrue(run.getFinalAnswer().contains("需优先处理 〔第 1 轮 #1〕"), run.getFinalAnswer());
        assertTrue(run.getFinalAnswer().contains("待核实的分歧"));
        assertEquals(1, events.stream().filter(event -> event.type() == AgentEvents.Type.CONTENT).count());
        assertFalse(events.toString().contains("原始检索结论") || events.toString().contains("teamReceipt"));
        assertTrue(prompts.getLast().contains("接收方已分析") && prompts.getLast().contains("1.2"));
        assertFalse(prompts.getLast().contains("内部任务") || prompts.getLast().contains("仅供核验"));
        assertFalse(prompts.getLast().contains("[D1:"));
        assertTrue(run.getFinalAnswer().contains("[D1:"));
        var frames = inbox.getChatProgress(run.getId());
        var summary = frames.stream().filter(frame -> "summary".equals(frame.node())).findFirst().orElseThrow();
        assertEquals(2, summary.data().get("conclusions"));
        assertEquals(1, summary.data().get("conflicts"));
        assertFalse(frames.toString().contains("teamReceipt") || frames.toString().contains("需优先处理"));
        assertTrue(inbox.getSteps(run.getId()).stream().noneMatch(step -> step.getStepOutput() != null
                && step.getStepOutput().contains("teamReceipt")));
        var view = sources.read(run.getId());
        assertFalse(view.restricted(), view.toString());
        var result = view.teamResult();
        assertNotNull(result);
        assertEquals(3, result.findings().size());
        assertTrue(result.findings().getLast().conflict());
        var finding = result.findings().getFirst();
        assertEquals("需优先处理", finding.text());
        assertEquals("1.1", finding.contributions().getFirst().ref());
        var source = finding.contributions().getLast();
        assertTrue(source.upstream());
        assertEquals("1.2", source.ref());
        assertEquals(List.of(view.tools().getFirst().seq()), source.toolSeqs());
        assertEquals(1, view.tools().getFirst().citations().size());
        assertFalse(view.toString().contains("仅供核验") || view.toString().contains("原始检索结论"));

        // 归档回答被截断后，不允许把原本的区间贴到另一段文本。
        jdbc.update("UPDATE ai_agent_run SET final_answer='截断' WHERE id=?", run.getId());
        assertNull(sources.read(run.getId()).teamResult());
        jdbc.update("UPDATE ai_agent_run SET final_answer=? WHERE id=?", run.getFinalAnswer(), run.getId());

        // 仅撤掉接收方的绑定。原检索人仍有权查看，不能借此展示接收方的衍生判断。
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(1, List.of()));
        var revoked = sources.read(run.getId());
        assertTrue(revoked.restricted());
        assertEquals(1, revoked.teamResult().hidden());
        assertEquals(2, revoked.teamResult().findings().size());
        assertFalse(revoked.toString().contains("需优先处理"));
        jdbc.update("UPDATE ai_document SET content='已修改' WHERE id=1");
        var changed = sources.read(run.getId());
        assertTrue(changed.tools().isEmpty());
        assertEquals(2, changed.teamResult().hidden());
        assertEquals("独立建议", changed.teamResult().findings().getFirst().text());
        team.setTaskPlan(null);
        assertNull(sources.read(run.getId()).teamResult());
        verify(llm, times(1)).streamFrames(any(), any());
        UserContext.get().setUserId(USER + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> sources.read(run.getId())).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> sources.read(run.getId())).getCode());
    }

    /** 兼容数字编号的旧步骤。编号格式错误时只隐藏关联判断，不能借宽松类型转换恢复证据。 */
    @Test
    void teamSourcesAcceptArchivedNumericIdsButRejectMalformedText() {
        var run = runSynthesis(new CopyOnWriteArrayList<>(), false);
        String read = "SELECT step_output FROM ai_agent_run_step WHERE run_id=? AND tool_name='document_search'";
        String update = "UPDATE ai_agent_run_step SET step_output=? WHERE run_id=? AND tool_name='document_search'";
        String raw = jdbc.queryForObject(read, String.class, run.getId());
        String id = "\"documentId\":\"1\"";
        assertTrue(raw.contains(id));
        assertFalse(sources.read(run.getId()).restricted());
        jdbc.update(update, raw.replace(id, "\"documentId\":1"), run.getId());
        assertFalse(sources.read(run.getId()).restricted());
        jdbc.update(update, raw.replace(id, "\"documentId\":\"01\""), run.getId());
        var view = sources.read(run.getId());
        assertTrue(view.restricted());
        assertEquals(2, view.teamResult().hidden());
        assertEquals("独立建议", view.teamResult().findings().getFirst().text());
    }

    @Test
    void synthesisDoesNotStreamUnverifiedTextWhenDocumentChangesDuringSummary() {
        var events = new CopyOnWriteArrayList<AgentEvents.AgentEvent>();
        var run = runSynthesis(events, true);
        assertEquals("FAILED", run.getStatus());
        assertTrue(events.stream().noneMatch(event -> event.type() == AgentEvents.Type.CONTENT));
        assertFalse(events.toString().contains("需优先处理"));
        assertNull(sources.read(run.getId()).teamResult());
        var failed = inbox.getSteps(run.getId()).stream().filter(s -> "summary".equals(s.getNodeName())).findFirst().orElseThrow();
        assertEquals("FAILED", failed.getStatus());
        assertEquals(66, failed.getTokensIn());
        assertEquals(20, failed.getTokensOut());
        assertFalse(failed.getStepOutput().contains("需优先处理"));
    }

    /** 同批反向分派。第一项等待第三、四项，第二项的审批不应拖住这条独立分支。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void batchReleasesReadyBranchAndDoesNotRepeatItsSuccessOrFailure(boolean succeed) {
        structuredTeam();
        var sources = new AtomicInteger();
        var sibling = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) {
                return supervisorCalls.incrementAndGet() == 1 ? response("""
                        {"action":"dispatch","calls":[{"agent":"approval-test","task":"最终分析"},
                        {"agent":"sibling","task":"独立核准"},{"agent":"upstream","task":"内部任务甲"},
                        {"agent":"upstream","task":"内部任务乙"}]}
                        """) : response("""
                        {"action":"final","answer":"总结"}
                        """);
            }
            if (text.startsWith("sibling")) return response(sibling.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}"
                    : "{\"action\":\"final\",\"answer\":\"独立反馈\"}");
            if (text.startsWith("upstream")) {
                sources.incrementAndGet();
                if (!succeed && text.contains("任务乙")) throw new BusinessException("上游模拟失败");
                return response(text.contains("任务甲")
                        ? "{\"action\":\"final\",\"answer\":\"交付甲\"}" : "{\"action\":\"final\",\"answer\":\"交付乙\"}");
            }
            decisions.incrementAndGet();
            prompts.add(text);
            return response("{\"action\":\"final\",\"answer\":\"分析完毕\"}");
        });
        var run = start(true);
        var id = run.getId();
        assertEquals("WAITING_APPROVAL", run.getStatus(), run.getErrorMsg());
        assertEquals(2, sources.get());
        assertEquals(succeed ? 1 : 0, decisions.get());
        var frames = inbox.getChatProgress(id);
        var dependencies = List.of(3, 4);
        assertTrue(frames.stream().anyMatch(f -> "supervisor".equals(f.node())
                && dependencies.equals(f.data().get("dependsOn")) && Integer.valueOf(1).equals(f.data().get("assignment"))));
        var receipt = frames.stream().filter(f -> "expert_handoff".equals(f.node())).findFirst().orElseThrow();
        assertEquals(succeed ? "SUCCESS" : "SKIPPED", receipt.data().get("status"));
        assertEquals(List.of(Map.of("round", 1, "assignment", 3), Map.of("round", 1, "assignment", 4)),
                receipt.data().get("sources"));
        if (succeed) {
            assertTrue(prompts.getFirst().contains("交付甲") && prompts.getFirst().contains("交付乙"));
            assertFalse(prompts.getFirst().contains("内部任务") || prompts.getFirst().contains("独立核准"));
        }
        assertFalse(frames.toString().contains("内部任务") || frames.toString().contains("交付甲"));
        resolveBatch(id, true, "sibling");
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus(), runs.selectById(id).getErrorMsg());
        assertEquals(1, toolCalls.get());
        assertEquals(2, sources.get());
        assertEquals(succeed ? 1 : 0, decisions.get());
        assertEquals(4, inbox.getChatProgress(id).stream().filter(f -> "expert_report".equals(f.node())).count());
    }

    /** 同一成员两次分派只有第二项失败。恢复只补第二项和下游，审批后仍不能再派第一项。 */
    @Test
    void recoveryResumesOnlyMissingPositionAndApprovesNewWorkOnce() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject");
        var first = new AtomicInteger();
        var second = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1 ? response("""
                    {"action":"dispatch","calls":[{"agent":"upstream","task":"任务甲"},
                    {"agent":"upstream","task":"任务乙"},{"agent":"approval-test","task":"分级"}]}
                    """) : response("{\"action\":\"final\",\"answer\":\"请总结\"}");
            if (text.startsWith("upstream")) {
                if (text.contains("任务甲")) {
                    first.incrementAndGet();
                    return response("{\"action\":\"final\",\"answer\":\"结论甲\"}");
                }
                if (second.incrementAndGet() == 1) throw new BusinessException(504, "临时超时");
                return response("{\"action\":\"final\",\"answer\":\"结论乙\"}");
            }
            assertTrue(text.contains("结论甲") && text.contains("结论乙"));
            return response(decisions.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}"
                    : "{\"action\":\"final\",\"answer\":\"已分级\"}");
        });
        var original = runner.runTeamStream(team, 170L, USER, "CONVERSATION", "分级", null, event -> {});
        var id = original.getId();
        assertEquals("SUCCEEDED", original.getStatus(), original.getErrorMsg());
        assertEquals(0, decisions.get());
        var view = sources.read(id);
        assertNotNull(view.recovery(), view.toString());
        assertEquals("1.1", view.recovery().reused().getFirst().ref());
        assertEquals("1.2", view.recovery().failed().getFirst().ref());
        assertEquals("1.3", view.recovery().waiting().getFirst().ref());
        assertFalse(AgentJson.write(view).contains("任务乙"));
        assertFalse(inbox.getChatProgress(id).toString().contains("teamRecovery"));
        assertTrue(inbox.getSteps(id).stream().noneMatch(s -> s.getStepOutput().contains("teamRecovery")));
        var selected = List.of("1.2");
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 170L, null, team));
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 170L, team, "改题", selected));
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 171L, team, "分级", selected));
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 170L, team, "分级", List.of("1.1")));
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 170L, team, "分级", List.of()));
        var accepted = sources.requireRecovery(id, 170L, team, "分级", selected);
        var duplicate = sources.requireRecovery(id, 170L, team, "分级", selected);
        var retry = runner.recoverTeam(accepted, team, event -> {});
        assertEquals("WAITING_APPROVAL", retry.getStatus(), retry.getErrorMsg());
        assertEquals(0, toolCalls.get());
        assertThrows(DuplicateKeyException.class, () -> runner.recoverTeam(duplicate, team, event -> {}));
        assertNull(sources.read(id).recovery());
        resolveBatch(retry.getId(), true, config.getAgentName());
        assertEquals("SUCCEEDED", runs.selectById(retry.getId()).getStatus());
        assertEquals(1, toolCalls.get());
        assertEquals(1, first.get());
        assertEquals(2, second.get());
        assertEquals(2, supervisorCalls.get());
        assertTrue(inbox.getChatProgress(retry.getId()).stream().anyMatch(f -> Boolean.TRUE.equals(f.data().get("reused"))));
        var recovered = sources.read(retry.getId());
        assertTrue(recovered.teamResult().missing().isEmpty(), recovered.toString());
        assertEquals(1, recovered.tools().size());
        assertEquals(id.toString(), recovered.retryOfRunId());
    }

    /** 恢复跨轮交接后，即使待审批的工具仍获授权，也要在展示及提交时重新核对原运行的文档来源。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recoveryReviewRejectsRevokedEvidenceBeforeApproval(boolean revokeOwner) {
        structuredTeam();
        seedKnowledge();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject",
                "ai:agent:knowledge", "ai:document:query");
        long upstream = TeamTaskPlan.read(team).rules().getFirst().agentId();
        access.updateKnowledge(upstream, new KnowledgeUpdate(0, List.of(1L)));
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        var searches = new AtomicInteger();
        var retries = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String prompt = inv.<ChatRequest>getArgument(0).getContent();
            if (prompt.contains("团队专家清单")) return response(switch (supervisorCalls.incrementAndGet()) {
                case 1 -> """
                        {"action":"dispatch","calls":[{"agent":"upstream","task":"查证"},
                        {"agent":"upstream","task":"补充口径"}]}
                        """;
                case 2 -> """
                        {"action":"dispatch","agent":"approval-test","task":"复核"}
                        """;
                default -> "{\"action\":\"final\",\"answer\":\"汇总\"}";
            });
            if (prompt.startsWith("upstream") && prompt.contains("补充口径")) {
                if (retries.incrementAndGet() == 1) throw new BusinessException(504, "超时");
                return response("{\"action\":\"final\",\"answer\":\"补充说明\"}");
            }
            if (prompt.startsWith("upstream")) return response(searches.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"document_search\",\"args\":{\"keyword\":\"证据\"}}]}"
                    : "{\"action\":\"final\",\"answer\":\"原交付\"}");
            return response("{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}");
        });
        var original = runner.runTeamStream(team, 176L, USER, "CONVERSATION", "核对", null, event -> {});
        var plan = sources.requireRecovery(original.getId(), 176L, team, "核对", List.of("1.2"));
        var id = runner.recoverTeam(plan, team, event -> {}).getId();
        var before = chatApprovals.review(id);
        assertTrue(before.canApprove(), before.toString());
        var stale = new Decision(pending(id).getId(), before.version(), true, null);
        access.updateKnowledge(revokeOwner ? upstream : config.getId(), new KnowledgeUpdate(1, List.of()));
        var after = chatApprovals.review(id);
        assertTrue(after.unavailable() && after.calls().isEmpty() && !after.canApprove() && after.canReject());
        assertEquals(409, assertThrows(BusinessException.class, () ->
                transaction.executeWithoutResult(tx -> chatApprovals.decide(id, stale))).getCode());
        assertEquals(stale.todoId(), pending(id).getId());
        assertNull(resumeRows.selectById(stale.todoId()));
        assertEquals(0, toolCalls.get());
        assertEquals(2, searches.get());
        assertEquals(2, retries.get());
    }

    /** 总结失败、成员决策失败两条路径都不能重新检索。回看沿用原步骤，撤权后不再展示衍生结论。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recoveryUsesOriginalEvidenceWithoutRepeatingDocumentSearch(boolean summaryFailed) {
        structuredTeam();
        seedKnowledge();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:knowledge", "ai:document:query");
        long upstream = TeamTaskPlan.read(team).rules().getFirst().agentId();
        access.updateKnowledge(upstream, new KnowledgeUpdate(0, List.of(1L)));
        var summaries = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1
                    ? response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"upstream\",\"task\":\"查证\"}]}")
                    : response("{\"action\":\"final\",\"answer\":\"总结\"}");
            if (decisions.incrementAndGet() == 1) return response("""
                    {"action":"tool","calls":[{"tool":"document_search","args":{"keyword":"证据"}}]}
                    """);
            if (!summaryFailed && decisions.get() == 2) throw new BusinessException(502, "上游暂不可用");
            assertTrue(text.contains("仅供核验"));
            return response("{\"action\":\"final\",\"answer\":\"有依据\"}");
        });
        doAnswer(inv -> {
            if (summaries.incrementAndGet() == 1 && summaryFailed) return Flux.error(new BusinessException(502, "总结失败"));
            return Flux.just(StreamFrame.content("""
                    {"conclusions":[{"text":"已核对","sources":["1.1"]}],"conflicts":[]}
                    """), StreamFrame.done(11L, 7L));
        }).when(llm).streamFrames(any(), any());
        var original = runner.runTeamStream(team, 172L, USER, "CONVERSATION", "核对", null, event -> {});
        assertEquals(summaryFailed ? "FAILED" : "SUCCEEDED", original.getStatus(), original.getErrorMsg());
        var view = sources.read(original.getId());
        assertNotNull(view.recovery(), view.toString());
        assertEquals(summaryFailed, view.recovery().failed().isEmpty());
        var selected = summaryFailed ? List.<String>of() : List.of("1.1");
        var accepted = sources.requireRecovery(original.getId(), 172L, team, "核对", selected);
        var retry = runner.recoverTeam(accepted, team, event -> {});
        assertEquals("SUCCEEDED", retry.getStatus(), retry.getErrorMsg());
        assertEquals(2, supervisorCalls.get());
        assertEquals(summaryFailed ? 2 : 3, decisions.get());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE run_id=? AND step_type='TOOL'",
                Integer.class, retry.getId()));
        var result = sources.read(retry.getId());
        assertFalse(result.restricted(), result.toString());
        assertEquals(view.tools().getFirst().stepId(), result.tools().getFirst().stepId());
        assertEquals(original.getId().toString(), result.tools().getFirst().sourceRunId());
        assertEquals(List.of(view.tools().getFirst().seq()),
                result.teamResult().findings().getFirst().contributions().getFirst().toolSeqs());
        jdbc.update("UPDATE ai_document SET content='已修改' WHERE id=1");
        assertTrue(sources.read(retry.getId()).teamResult().findings().isEmpty());
    }

    /** 同一次分派失败后，其他人、旧确认和缺损的检查点都不能成为重新调度或调用的入口。 */
    @Test
    void recoveryRechecksOwnershipRoleAndCheckpointIntegrity() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run");
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String prompt = inv.<ChatRequest>getArgument(0).getContent();
            if (prompt.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1
                    ? response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"sibling\",\"task\":\"未完成的分派\"}]}")
                    : response("{\"action\":\"final\",\"answer\":\"请总结\"}");
            decisions.incrementAndGet();
            throw new BusinessException(504, "模拟临时失败");
        });
        var run = runner.runTeamStream(team, 178L, USER, "CONVERSATION", "汇总", null, event -> {});
        var id = run.getId();
        assertNull(sources.read(id).teamBills());
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:cost:query");
        var preview = sources.read(id);
        assertTrue(preview.teamBills().isEmpty());
        assertNotNull(preview.recovery());
        var selection = List.of("1.1");
        UserContext.get().setUserId(72L);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> sources.requireRecovery(id, 178L, team, "汇总", selection)).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> sources.read(id)).getCode());
        TenantContextHolder.setTenantId(TENANT);
        String plan = team.getTaskPlan();
        team.setTaskPlan(plan.replace("核实口径", "新口径"));
        assertNull(sources.read(id).recovery());
        team.setTaskPlan(plan);
        var queued = sources.requireRecovery(id, 178L, team, "汇总", selection);
        jdbc.update("UPDATE ai_agent_checkpoint SET state=REPLACE(state,'未完成的分派','其他任务') WHERE run_id=?", id);
        assertEquals(409, assertThrows(BusinessException.class,
                () -> sources.requireRecovery(id, 178L, team, "汇总", selection)).getCode());
        jdbc.update("DELETE FROM ai_agent_checkpoint WHERE run_id=?", id);
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 178L, team, "汇总", selection));
        sourceIdentity("ai:agent:query");
        var denied = runner.recoverTeam(queued, team, event -> {});
        assertEquals("FAILED", denied.getStatus(), denied.getErrorMsg());
        assertEquals("ACCESS_DENIED", denied.getFailureCode());
        assertEquals(1, decisions.get());
        assertEquals(2, supervisorCalls.get());
    }

    /** 工具已经完成但后续决策失败，不能从头再触发该工具。无法按坐标复核的历史拒绝整组重做。 */
    @Test
    void recoveryNeverRestartsAnAlreadyApprovedRead() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject");
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String prompt = inv.<ChatRequest>getArgument(0).getContent();
            if (prompt.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1
                    ? response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"sibling\",\"task\":\"核对\"}]}")
                    : response("{\"action\":\"final\",\"answer\":\"请总结\"}");
            if (decisions.incrementAndGet() == 1) return response("""
                    {"action":"tool","calls":[{"tool":"approval_read","args":{}}]}
                    """);
            throw new BusinessException(504, "模拟临时失败");
        });
        var id = runner.runTeamStream(team, 179L, USER, "CONVERSATION", "汇总", null, event -> {}).getId();
        resolveBatch(id, true, "sibling");
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus());
        assertEquals(1, toolCalls.get());
        assertNull(sources.read(id).recovery());
        assertThrows(BusinessException.class, () -> sources.requireRecovery(id, 179L, team, "汇总", List.of("1.1")));
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 179L, null, team));
    }

    /** 未选中的失败项保持缺失。另一项补齐后原第二轮接收方可以继续，主管不重新分派。 */
    @Test
    void recoveryPreservesLaterRoundAndLeavesUnselectedFailureAlone() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run");
        var skipped = new AtomicInteger();
        var repaired = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return response(switch (supervisorCalls.incrementAndGet()) {
                case 1 -> """
                        {"action":"dispatch","calls":[{"agent":"sibling","task":"不补"},
                        {"agent":"upstream","task":"补齐"}]}
                        """;
                case 2 -> """
                        {"action":"dispatch","calls":[{"agent":"approval-test","task":"接收"}]}
                        """;
                default -> "{\"action\":\"final\",\"answer\":\"请总结\"}";
            });
            if (text.startsWith("sibling")) {
                skipped.incrementAndGet();
                throw new BusinessException(504, "独立项超时");
            }
            if (text.startsWith("upstream")) {
                if (repaired.incrementAndGet() == 1) throw new BusinessException(504, "前置项超时");
                return response("{\"action\":\"final\",\"answer\":\"已补齐前置\"}");
            }
            assertTrue(text.contains("已补齐前置"));
            decisions.incrementAndGet();
            return response("{\"action\":\"final\",\"answer\":\"综合完成\"}");
        });
        var parent = runner.runTeamStream(team, 181L, USER, "CONVERSATION", "分析", null, event -> {});
        var view = sources.read(parent.getId());
        assertEquals(2, view.recovery().failed().size());
        assertEquals("2.1", view.recovery().waiting().getFirst().ref());
        var plan = sources.requireRecovery(parent.getId(), 181L, team, "分析", List.of("1.2"));
        var retry = runner.recoverTeam(plan, team, event -> {});
        assertEquals("SUCCEEDED", retry.getStatus(), retry.getErrorMsg());
        assertEquals(3, supervisorCalls.get());
        assertEquals(1, skipped.get());
        assertEquals(2, repaired.get());
        assertEquals(1, decisions.get());
        assertEquals(List.of("1.1"), sources.read(retry.getId()).teamResult().missing());
    }

    /** 失败的只读工具在新运行重新决策和提审，先前审批只覆盖原参数和原检查点。 */
    @Test
    void recoveryRequiresAFreshApprovalAfterConfirmedReadFailure() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject");
        failReadOnce.set(true);
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1
                    ? response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"sibling\",\"task\":\"核对\"}]}")
                    : response("{\"action\":\"final\",\"answer\":\"请总结\"}");
            return response(decisions.incrementAndGet() % 2 == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}"
                    : "{\"action\":\"final\",\"answer\":\"核对完成\"}");
        });
        var parent = runner.runTeamStream(team, 182L, USER, "CONVERSATION", "核对", null, event -> {}).getId();
        var firstTodo = pending(parent).getId();
        resolveBatch(parent, true, "sibling");
        assertEquals(1, toolCalls.get());
        var view = sources.read(parent);
        assertNotNull(view.recovery(), view.toString());
        var plan = sources.requireRecovery(parent, 182L, team, "核对", List.of("1.1"));
        var retry = runner.recoverTeam(plan, team, event -> {});
        assertEquals("WAITING_APPROVAL", retry.getStatus(), retry.getErrorMsg());
        assertFalse(firstTodo.equals(pending(retry.getId()).getId()));
        assertEquals(1, toolCalls.get());
        resolveBatch(retry.getId(), true, "sibling");
        assertEquals(2, toolCalls.get());
        assertEquals(2, supervisorCalls.get());
        assertTrue(sources.read(retry.getId()).teamResult().missing().isEmpty());
    }

    /** 首次主管请求失败时没有可恢复的分派，仍可按原有文本确认流程重试。 */
    @Test
    void recoveryKeepsNormalRetryWhenFirstSupervisorCallFailed() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run");
        when(llm.chatForDecision(any(), any(), any(), any())).thenThrow(new BusinessException(504, "调度超时"));
        var original = runner.runTeamStream(team, 183L, USER, "CONVERSATION", "核验", null, event -> {});
        assertEquals("FAILED", original.getStatus());
        var view = sources.read(original.getId());
        assertNull(view.recovery());
        assertNotNull(view.retryTarget(), view.toString());
        assertEquals(original.getId(), sources.requireRetry(original.getId(), 183L, null, team).getId());
    }

    private void resolveBatch(Long runId, boolean approved, String expectedExpert) {
        var card = chatApprovals.review(runId);
        assertTrue(card.canApprove(), card.toString());
        assertEquals(1, card.calls().size());
        assertEquals(expectedExpert, card.calls().getFirst().expert());
        var decision = new Decision(pending(runId).getId(), card.version(), approved, approved ? null : "不通过");
        transaction.executeWithoutResult(ignored -> chatApprovals.decide(runId, decision));
        worker().recover();
    }

    /** 首次审批只批准上游检索。接收方只能在实际交付后启动，自己的工具必须独立提审。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void batchApprovesOnlyTheCurrentFrontier(boolean approve) {
        structuredTeam();
        doAnswer(inv -> Flux.just(StreamFrame.content("""
                {"conclusions":[{"text":"复核建议","sources":["1.1"]}],"conflicts":[]}
                """), StreamFrame.done(32L, 8L))).when(llm).streamFrames(any(), any());
        seedKnowledge();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:knowledge", "ai:document:query",
                "ai:agent:approve", "ai:agent:reject");
        long source = TeamTaskPlan.read(team).rules().getFirst().agentId();
        access.updateKnowledge(source, new KnowledgeUpdate(0, List.of(1L)));
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        access.updateTools(source, new ToolUpdate(0, List.of("document_search"), Map.of("document_search", "ALWAYS")));
        var sourceCalls = new AtomicInteger();
        var independent = new AtomicInteger();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (text.contains("团队专家清单")) return supervisorCalls.incrementAndGet() == 1 ? response("""
                    {"action":"dispatch","calls":[{"agent":"approval-test","task":"独立评估"},
                    {"agent":"upstream","task":"检索"},{"agent":"sibling","task":"并行执行"}]}
                    """) : response("{\"action\":\"final\",\"answer\":\"总结\"}");
            if (text.startsWith("sibling")) {
                independent.incrementAndGet();
                return response("{\"action\":\"final\",\"answer\":\"同轮无关结论\"}");
            }
            if (text.startsWith("upstream")) return response(sourceCalls.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"document_search\",\"args\":{\"keyword\":\"证据\"}}]}"
                    : "{\"action\":\"final\",\"answer\":\"检索结论\"}");
            prompts.add(text);
            return response(decisions.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}"
                    : "{\"action\":\"final\",\"answer\":\"评估完成\"}");
        });
        var run = start(true);
        var id = run.getId();
        assertEquals("WAITING_APPROVAL", run.getStatus(), run.getErrorMsg());
        assertEquals(1, independent.get());
        assertEquals(0, decisions.get());
        var first = pending(id).getId();
        resolveBatch(id, approve, "upstream");
        assertEquals(0, toolCalls.get());
        if (approve) {
            var second = runs.selectById(id);
            assertEquals("WAITING_APPROVAL", second.getStatus(), second.getErrorMsg());
            assertNotEquals(first, pending(id).getId());
            assertEquals(1, decisions.get());
            assertTrue(prompts.getFirst().contains("检索结论"));
            assertFalse(prompts.getFirst().contains("同轮无关结论") || prompts.getFirst().contains("仅供核验"));
            resolveBatch(id, true, config.getAgentName());
        }
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus(), runs.selectById(id).getErrorMsg());
        assertEquals(approve ? 1 : 0, toolCalls.get());
        assertEquals(approve ? 2 : 0, decisions.get());
        assertEquals(1, independent.get());
        assertEquals(approve ? 2 : 1, sourceCalls.get());
        var handoffs = inbox.getChatProgress(id).stream().filter(f -> "expert_handoff".equals(f.node())).toList();
        assertEquals(1, handoffs.size());
        assertEquals(approve ? "SUCCESS" : "SKIPPED", handoffs.getFirst().data().get("status"));
        var result = sources.read(id).teamResult();
        assertNotNull(result);
        if (approve) {
            var evidence = result.findings().getFirst().contributions();
            assertEquals(2, evidence.size());
            assertEquals(1, evidence.getFirst().toolSeqs().size());
            assertEquals(1, evidence.getLast().toolSeqs().size());
            assertNotEquals(evidence.getFirst().toolSeqs(), evidence.getLast().toolSeqs());
        } else {
            assertTrue(result.findings().isEmpty());
            assertTrue(result.unlinked());
            assertEquals(List.of("1.1", "1.2"), result.missing());
        }
    }

    private AiAgentRun startHandoff() {
        structuredTeam();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String prompt = inv.<ChatRequest>getArgument(0).getContent();
            prompts.add(prompt);
            if (prompt.contains("团队专家清单")) {
                return switch (supervisorCalls.incrementAndGet()) {
                    case 1 -> response("""
                            {"action":"dispatch","calls":[{"agent":"upstream","task":"内部任务甲"},
                            {"agent":"sibling","task":"内部任务乙"},{"agent":"upstream","task":"内部任务丙"}]}
                            """);
                    case 2 -> response("""
                            {"action":"dispatch","agent":"approval-test","task":"评估影响"}
                            """);
                    default -> response("""
                            {"action":"final","answer":"请汇总"}
                            """);
                };
            }
            if (prompt.startsWith("upstream")) return response(prompt.contains("内部任务甲")
                    ? "{\"action\":\"final\",\"answer\":\"上游结论甲\"}" : "{\"action\":\"final\",\"answer\":\"上游结论丙\"}");
            if (prompt.startsWith("sibling")) return response("{\"action\":\"final\",\"answer\":\"未授权结论乙\"}");
            return response(decisions.incrementAndGet() == 1
                    ? "{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}"
                    : "{\"action\":\"final\",\"answer\":\"下游已交付\"}");
        });
        return start(true);
    }

    /** 运行图、审批恢复和步骤归档共用同一份分工。只交付结论，调度与展示层均不接触交接正文。 */
    @Test
    void handoffSurvivesApprovalAndOnlySharesDesignatedResults() {
        var run = startHandoff();
        assertEquals("WAITING_APPROVAL", run.getStatus(), run.getErrorMsg());
        var id = run.getId();
        var decision = new Decision(pending(id).getId(), chatApprovals.review(id).version(), true, null);
        transaction.executeWithoutResult(tx -> chatApprovals.decide(id, decision));
        worker().recover();
        var done = runs.selectById(id);
        assertEquals("SUCCEEDED", done.getStatus(), done.getErrorMsg());
        assertEquals("已综合", done.getFinalAnswer());
        assertEquals(1, toolCalls.get());
        var recipients = prompts.stream().filter(text -> text.startsWith("专家提示词")).toList();
        assertEquals(2, recipients.size());
        for (String text : recipients) {
            assertTrue(text.contains("上游结论甲") && text.contains("上游结论丙") && text.contains("分级建议"));
            assertFalse(text.contains("未授权结论乙") || text.contains("内部任务"));
        }
        assertTrue(prompts.stream().filter(text -> text.contains("团队专家清单"))
                .noneMatch(text -> text.contains("上游结论") || text.contains("未授权结论")));
        assertTrue(prompts.getLast().contains("下游已交付"));
        var frames = inbox.getChatProgress(id);
        var receipts = frames.stream().filter(f -> "expert_handoff".equals(f.node())).toList();
        assertEquals(1, receipts.size());
        assertEquals(List.of(Map.of("round", 1, "assignment", 1), Map.of("round", 1, "assignment", 3)),
                receipts.getFirst().data().get("sources"));
        assertTrue(frames.toString().contains("分级建议"));
        assertFalse(frames.toString().contains("内部任务") || frames.toString().contains("上游结论"));
    }

    @Test
    void handoffRejectsModelSuppliedSourcesBeforeExpertWork() {
        structuredTeam();
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            supervisorCalls.incrementAndGet();
            return response("""
                    {"action":"dispatch","calls":[{"agent":"approval-test","task":"评估影响","sources":[42]}]}
                    """);
        });
        var run = start(true);
        assertEquals("FAILED", run.getStatus(), run.getErrorMsg());
        assertEquals(2, supervisorCalls.get());
        assertEquals(0, toolCalls.get());
        assertTrue(inbox.getChatProgress(run.getId()).stream().noneMatch(f -> f.node().startsWith("expert_")));
    }

    @Test
    void handoffSkipsPrematureDispatchWithoutStartingTheRecipient() {
        structuredTeam();
        sourceIdentity("ai:agent:query", "ai:agent:run");
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String text = inv.<ChatRequest>getArgument(0).getContent();
            if (!text.contains("团队专家清单")) decisions.incrementAndGet();
            return response(supervisorCalls.incrementAndGet() == 1
                    ? "{\"action\":\"dispatch\",\"agent\":\"approval-test\",\"task\":\"评估影响\"}"
                    : "{\"action\":\"final\",\"answer\":\"总结\"}");
        });
        var run = start(true);
        assertEquals("SUCCEEDED", run.getStatus(), run.getErrorMsg());
        assertEquals(0, decisions.get());
        assertEquals(0, toolCalls.get());
        var frames = inbox.getChatProgress(run.getId());
        assertTrue(frames.stream().anyMatch(f -> "expert_handoff".equals(f.node()) && "SKIPPED".equals(f.data().get("status"))));
        assertTrue(frames.stream().anyMatch(f -> "expert_report".equals(f.node()) && Boolean.FALSE.equals(f.data().get("delivered"))));
        assertEquals(List.of("1.1"), sources.read(run.getId()).teamResult().missing());
        verify(llm, times(0)).streamFrames(any(), any());
    }

    @Test
    void handoffRevokedDuringApprovalCannotStartThePendingTool() {
        var run = startHandoff();
        assertEquals("WAITING_APPROVAL", run.getStatus(), run.getErrorMsg());
        var id = run.getId();
        transaction.executeWithoutResult(tx -> inbox.handleTodo(pending(id).getId(), true, "通过"));
        team.setTaskPlan(null);
        worker().recover();
        assertEquals(0, toolCalls.get());
        assertEquals(1, decisions.get());
        assertFalse(AiAgentRun.STATUS_SUCCEEDED.equals(runs.selectById(id).getStatus()));
    }

    /** 同一成员接两项任务，一项等待审批，另一项先汇报。恢复不能重派或把工具归给另一项。 */
    @Test
    void teamProgressFollowsDispatchAcrossApprovalAndReplay() {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            ChatRequest request = inv.getArgument(0);
            if (request.getContent().contains("团队专家清单")) {
                return supervisorCalls.incrementAndGet() == 1 ? response("""
                        {"action":"dispatch","calls":[{"agent":"approval-test","task":"内部任务甲"},
                        {"agent":"approval-test","task":"内部任务乙"}]}
                        """) : response("""
                        {"action":"final","answer":"团队完成"}
                        """);
            }
            if (request.getContent().contains("内部任务甲") && decisions.incrementAndGet() == 1) {
                return response("""
                        {"action":"tool","calls":[{"tool":"approval_read","args":{}}]}
                        """);
            }
            return response("""
                    {"action":"final","answer":"内部汇报"}
                    """);
        });
        var events = new CopyOnWriteArrayList<AgentEvents.AgentEvent>();
        var run = runner.runTeamStream(team, null, USER, "CONVERSATION", "检查记录", null, events::add, null);
        Long id = run.getId();
        assertEquals("WAITING_APPROVAL", run.getStatus(), run.getErrorMsg());
        var initial = inbox.getChatProgress(id);
        assertEquals(List.of(1, 2), initial.stream().filter(f -> "supervisor".equals(f.node()))
                .map(f -> f.data().get("assignment")).filter(Objects::nonNull).toList());
        assertEquals(1, initial.stream().filter(f -> "expert_approval".equals(f.node())).findFirst().orElseThrow()
                .data().get("assignment"));
        assertEquals(2, initial.stream().filter(f -> "expert_report".equals(f.node())).findFirst().orElseThrow()
                .data().get("assignment"));
        for (var frame : initial) {
            assertEquals(1, frame.data().get("round"));
            assertTrue(events.stream().anyMatch(e -> e.type().name().equals(frame.event()) && e.payload().equals(frame.data())),
                    frame.toString());
        }
        var decision = new Decision(pending(id).getId(), chatApprovals.review(id).version(), true, null);
        transaction.executeWithoutResult(tx -> chatApprovals.decide(id, decision));
        worker().recover();
        var frames = inbox.getChatProgress(id);
        assertEquals("SUCCEEDED", runs.selectById(id).getStatus());
        assertEquals(List.of(2, 1), frames.stream().filter(f -> "expert_report".equals(f.node()))
                .map(f -> f.data().get("assignment")).toList());
        assertEquals("APPROVED", frames.stream().filter(f -> "expert_resume".equals(f.node()))
                .findFirst().orElseThrow().data().get("approval"));
        var tool = frames.stream().filter(f -> "TOOL_RESULT".equals(f.event())).findFirst().orElseThrow().data();
        assertEquals(1, tool.get("round"));
        assertEquals(1, tool.get("assignment"));
        assertEquals("验收助手", tool.get("agentName"));
        assertFalse(frames.toString().contains("内部") || frames.toString().contains("approval-test"));
        var detail = inbox.getSteps(id);
        assertEquals(frames.size(), detail.size());
        assertTrue(detail.stream().allMatch(row -> frames.contains(row.getTeamProgress())));
        assertEquals(1, toolCalls.get());
        UserContext.get().setUserId(USER + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getChatProgress(id)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getSteps(id)).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getChatProgress(id)).getCode());
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getSteps(id)).getCode());
    }

    /** 主管采纳另一项汇报后仍可作答，失败分派的归属和状态必须保留，不能把异常原文交给协作卡片。 */
    @Test
    void teamProgressKeepsMemberFailureWhenSupervisorFinishes() {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            ChatRequest request = inv.getArgument(0);
            if (request.getContent().contains("团队专家清单")) {
                return supervisorCalls.incrementAndGet() == 1 ? response("""
                        {"action":"dispatch","calls":[{"agent":"approval-test","task":"核验甲"},
                        {"agent":"approval-test","task":"核验乙"}]}
                        """) : response("""
                        {"action":"final","answer":"已收集部分结果"}
                        """);
            }
            if (request.getContent().contains("核验甲")) {
                var failed = new ChatResponse();
                failed.setSuccess(false);
                failed.setErrorMessage("模拟异常原文");
                return failed;
            }
            return response("""
                    {"action":"final","answer":"核验乙完成"}
                    """);
        });
        var run = start(true);
        assertEquals("SUCCEEDED", run.getStatus(), run.getErrorMsg());
        var frames = inbox.getChatProgress(run.getId());
        var reports = frames.stream().filter(frame -> "expert_report".equals(frame.node()))
                .collect(java.util.stream.Collectors.toMap(f -> f.data().get("assignment"), f -> f.data().get("status")));
        assertEquals(Map.of(1, "FAILED", 2, "SUCCESS"), reports);
        assertFalse(frames.toString().contains("模拟异常原文"));
        assertEquals(0, toolCalls.get());
    }

    /** 后续专家再次暂停时，上一张卡片即使在另一个浏览器中仍处于确认步骤也不能批准新待办。 */
    @Test
    void chatApprovalDoesNotTransferToTheNextExpertInterruption() {
        stubDecisions(true);
        Long id = start(true).getId();
        var first = chatApprovals.review(id);
        var decision = new Decision(pending(id).getId(), first.version(), true, null);
        transaction.executeWithoutResult(tx -> chatApprovals.decide(id, decision));
        worker().recover();
        var second = chatApprovals.review(id);
        assertTrue(second.canApprove());
        assertNotEquals(first.todo().todoId(), second.todo().todoId());
        assertNotEquals(first.version(), second.version());
        assertEquals(second.todo(), inbox.getRun(id).getChatApproval());
        assertEquals(409, assertThrows(BusinessException.class,
                () -> transaction.executeWithoutResult(tx -> chatApprovals.decide(id, decision))).getCode());
        transaction.executeWithoutResult(tx -> chatApprovals.decide(id,
                new Decision(pending(id).getId(), second.version(), false, "不执行第二次")));
        worker().recover();
        assertEquals(1, toolCalls.get());
        assertEquals("REJECTED", inbox.getRun(id).getChatApproval().status());
        assertEquals(List.of("APPROVED", "REJECTED"), inbox.getChatProgress(id).stream()
                .filter(f -> "expert_resume".equals(f.node())).map(f -> f.data().get("approval")).toList());
    }

    /** 预览只读取最新待批检查点。参数或白名单版本改变时，旧请求不能批准另一组内容。 */
    @Test
    void chatPreviewShowsOnlyDeclaredArgumentsAndRejectsDifferentVersions() {
        when(llm.chatForDecision(any(), any(), any(), any())).thenReturn(response("""
                {"action":"tool","calls":[{"tool":"approval_read","args":{"query":"订单甲"}}]}
                """));
        Long id = start(false).getId();
        var todo = pending(id);
        var first = chatApprovals.review(id);
        assertEquals(Map.of("query", "订单甲"), first.calls().getFirst().parameters());
        access.updateTools(config.getId(), new ToolUpdate(0, List.of("approval_read")));
        var refreshed = chatApprovals.review(id);
        assertTrue(refreshed.canApprove());
        assertNotEquals(first.version(), refreshed.version());
        var stale = new Decision(todo.getId(), first.version(), true, null);
        assertEquals(409, assertThrows(BusinessException.class,
                () -> transaction.executeWithoutResult(tx -> chatApprovals.decide(id, stale))).getCode());
        jdbc.update("UPDATE ai_agent_checkpoint SET state=REPLACE(state,'订单甲','订单乙') WHERE run_id=?", id);
        var changed = chatApprovals.review(id);
        assertNotEquals(refreshed.version(), changed.version());
        assertEquals("订单乙", changed.calls().getFirst().parameters().get("query"));
        jdbc.update("UPDATE ai_agent_checkpoint SET state=REPLACE(state,'订单乙','token=private') WHERE run_id=?", id);
        var masked = chatApprovals.review(id);
        assertTrue(masked.unavailable() && masked.calls().isEmpty() && masked.canReject() && !masked.canApprove());
        assertFalse(masked.toString().contains("private"));
        assertEquals(409, assertThrows(BusinessException.class, () -> transaction.executeWithoutResult(tx ->
                chatApprovals.decide(id, new Decision(todo.getId(), masked.version(), true, null)))).getCode());
        assertEquals(0, toolCalls.get());
    }

    /** 模拟另一节点刚刚撤销审批角色，本节点登录态暂时仍有权限。不能继续审批或读取参数。 */
    @Test
    void chatApprovalRequiresFreshRightsEvenIfTheRequestStillHasThem() {
        stubDecisions(false);
        Long id = start(false).getId();
        var proxy = new ProxyFactory(new AgentChatApprovalController(chatApprovals));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var api = (AgentChatApprovalController) proxy.getProxy();
        assertThrows(AccessDeniedException.class, () -> api.review(id));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("owner", null,
                "ai:agent:query", "ai:agent:run", "ai:agent:approve", "ai:agent:reject"));
        var card = api.review(id).getData();
        var decision = new Decision(pending(id).getId(), card.version(), true, null);
        doAnswer(call -> {
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("caller", null, "ai:agent:query", "ai:agent:run"));
            return null;
        }).when(actor).restore(USER, TENANT);
        var revoked = api.review(id).getData();
        assertTrue(revoked.calls().isEmpty() && !revoked.canApprove() && !revoked.canReject());
        assertEquals(403, assertThrows(BusinessException.class,
                () -> transaction.executeWithoutResult(tx -> api.decide(id, decision))).getCode());
        assertNotNull(pending(id));
        assertEquals(0, toolCalls.get());
        assertNull(resumeRows.selectById(decision.todoId()));
    }

    private void sourceIdentity(String... permissions) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("owner", null, permissions));
        doAnswer(call -> {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("caller", null, permissions));
            return null;
        }).when(actor).restore(USER, TENANT);
    }

    /** 回看按原步骤核对文档及角色版本，改绑不会重写历史，修改原文会撤销定位。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void sourcesResolveOnlyOwnedEvidenceAndPinnedSkills(boolean teamRun) {
        seedKnowledge();
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:agent:knowledge", "ai:document:query");
        access.updateKnowledge(config.getId(), new KnowledgeUpdate(0, List.of(1L)));
        config.setSkillBindings(List.of("evidence-check@1"));
        if (teamRun) {
            jdbc.update("INSERT INTO ai_tenant_skill_binding (tenant_id, team_id, agent_id, bindings) VALUES "
                    + "(?,5,0,?),(?,5,?,?)", TENANT, "[\"builtin:action-list@1\"]", TENANT, config.getId(),
                    "[\"builtin:evidence-check@1\"]");
        }
        stubSearch("证据", false);
        var run = start(teamRun);
        jdbc.update("UPDATE ai_agent_config SET skill_bindings = '[]' WHERE id=?", config.getId());
        var view = sources.read(run.getId());
        assertFalse(view.restricted(), view.toString());
        assertEquals(teamRun ? 2 : 1, view.skills().size());
        assertTrue(view.skills().stream().anyMatch(skill -> "证据核对".equals(skill.name())));
        var tool = view.tools().getFirst();
        assertEquals(config.getId().toString(), tool.agentId());
        var position = tool.citations().getFirst();
        assertEquals("1", position.documentId());
        assertEquals(0, position.index());
        assertEquals(3, position.start());
        assertFalse(json.writeValueAsString(view).contains("仅供核验"));
        assertNull(view.retryTarget());
        jdbc.update("UPDATE ai_document SET content='已修改' WHERE id=1");
        assertTrue(sources.read(run.getId()).tools().isEmpty());
        UserContext.get().setUserId(USER + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> sources.read(run.getId())).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> sources.read(run.getId())).getCode());
    }

    /** 模型仍可总结超时结果。读取来源不再外发，确认后创建同会话的新运行并强制重新提审 FIRST。 */
    @Test
    void retryAfterTimeoutDoesNotReuseApprovalOrExecuteTwice() {
        configureMcp(true, "FIRST");
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:mcp:invoke", "ai:mcp:query", "ai:agent:approve");
        var first = pending(chat(161L).getId());
        transaction.executeWithoutResult(tx -> inbox.handleTodo(first.getId(), true, null));
        worker().recover();
        mcpTimeout.set(true);
        var original = chat(161L);
        Long id = original.getId();
        assertEquals("SUCCEEDED", original.getStatus());
        assertEquals("TIMEOUT", inbox.getRun(id).getChatIssue());
        var source = sources.read(id);
        assertEquals("TIMEOUT", source.issue());
        assertTrue(source.diagnostics());
        assertEquals(config.getAgentCode(), source.retryTarget().code());
        assertTrue(source.tools().getFirst().title().contains("octocat/Hello-World"));
        assertTrue(source.modelSteps() > 0);
        assertFalse(source.toString().contains("内部超时细节") || source.toString().contains("test-ref"));
        assertEquals(2, toolCalls.get());
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 162L, config, null));
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 161L, null, team));
        var approved = sources.requireRetry(id, 161L, config, null);
        var concurrent = sources.requireRetry(id, 161L, config, null);
        mcpTimeout.set(false);
        var retry = runner.retryChat(approved, config, null, "检查最新记录", event -> {});
        assertEquals("WAITING_APPROVAL", retry.getStatus());
        assertEquals(id, retry.getRetryOfRunId());
        var todo = pending(retry.getId());
        assertNull(todo.getApprovalScope());
        assertEquals(2, toolCalls.get());
        var calls = decisions.get();
        assertThrows(DuplicateKeyException.class, () -> runner.retryChat(concurrent, config, null, "重复提交", event -> {}));
        assertEquals(calls, decisions.get());
        assertEquals(409, assertThrows(BusinessException.class, () -> sources.requireRetry(id, 161L, config, null)).getCode());
        assertEquals(retry.getId().toString(), sources.read(id).retryRunId());
        assertNull(sources.read(id).retryTarget());
        transaction.executeWithoutResult(tx -> inbox.handleTodo(todo.getId(), true, null));
        worker().recover();
        assertEquals(3, toolCalls.get());
        assertEquals("SUCCEEDED", runs.selectById(retry.getId()).getStatus());
        // 决策样本没有用量。审批恢复后的总结末帧应只落入新运行，不能覆盖原来源。
        var retried = sources.read(retry.getId());
        assertEquals(id.toString(), retried.retryOfRunId());
        assertEquals(31L, retried.tokensIn());
        assertEquals(7L, retried.tokensOut());
        assertEquals(source.tokensIn(), sources.read(id).tokensIn());
        assertEquals("TIMEOUT", sources.read(id).issue());
    }

    /** 打开后撤权必须阻断确认。诊断权限不会授予查询权限，普通调用权限也看不到诊断入口。 */
    @Test
    void retryRechecksRoleAndGrantAfterReadingSources() {
        configureMcp(true, "NONE", true);
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:mcp:invoke");
        mcpTimeout.set(true);
        var id = chat(162L).getId();
        var view = sources.read(id);
        assertFalse(view.diagnostics());
        assertNotNull(view.retryTarget());
        doAnswer(call -> {
            SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("caller", null,
                    "ai:agent:query", "ai:agent:run", "ai:mcp:query"));
            return null;
        }).when(actor).restore(USER, TENANT);
        assertTrue(sources.read(id).tools().isEmpty());
        assertEquals(403, assertThrows(BusinessException.class, () -> sources.requireRetry(id, 162L, config, null)).getCode());
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:mcp:invoke");
        access.updateTools(config.getId(), new ToolUpdate(1, List.of(), Map.of()));
        assertFalse(sources.read(id).toString().contains("octocat"));
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 162L, config, null));
        assertEquals(1, toolCalls.get());
    }

    @Test
    void retryDoesNotReplayRejectionOrWaitingApproval() {
        configureMcp(true, "ALWAYS");
        sourceIdentity("ai:agent:query", "ai:agent:run", "ai:mcp:invoke", "ai:agent:reject");
        var id = chat(163L).getId();
        var todo = pending(id);
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 163L, config, null));
        transaction.executeWithoutResult(tx -> inbox.handleTodo(todo.getId(), false, "驳回"));
        worker().recover();
        assertEquals("REJECTED", sources.read(id).issue());
        assertThrows(BusinessException.class, () -> sources.requireRetry(id, 163L, config, null));
        assertEquals(0, toolCalls.get());
    }

    /** 实时和回看均保留一次工具调用的同一序号。回看禁止下发检查点、原始返回或其他人的步骤。 */
    @Test
    void chatProgressIsScopedAndDoesNotReplayTheTool() {
        String code = configureMcp(true, null, true);
        access.updateTools(config.getId(), new ToolUpdate(1, List.of(code), Map.of(code, "NONE")));
        var events = new CopyOnWriteArrayList<AgentEvents.AgentEvent>();
        var run = runner.runStream(config, 106L, USER, "CONVERSATION", "检查记录", null, events::add);
        assertEquals("SUCCEEDED", run.getStatus());
        var tool = events.stream().filter(e -> e.type().name().startsWith("TOOL_")).toList();
        assertEquals(List.of("TOOL_CALL", "TOOL_PROGRESS", "TOOL_PROGRESS", "TOOL_RESULT"),
                tool.stream().map(e -> e.type().name()).toList());
        assertEquals(1, tool.stream().map(e -> e.payload().get("seq")).distinct().count());
        assertEquals("工具查询", tool.get(2).payload().get("phase"));
        for (var event : tool) {
            assertEquals(run.getId().toString(), event.payload().get("runId"));
            assertEquals("Issue 列表", event.payload().get("toolTitle"));
            assertEquals("GITHUB", event.payload().get("serviceCode"));
            assertFalse(event.payload().containsKey("args") || event.payload().containsKey("output"));
        }
        var replay = inbox.getChatProgress(run.getId());
        var card = replay.stream().filter(frame -> "TOOL_RESULT".equals(frame.event())).toList();
        assertEquals(1, card.size());
        assertEquals(tool.getLast().payload(), card.getFirst().data());
        assertFalse(replay.toString().contains("test-ref") || replay.toString().contains("合成外部正文")
                || replay.toString().contains("octocat") || replay.toString().contains(code));
        assertEquals(1, toolCalls.get());
        UserContext.get().setUserId(USER + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getChatProgress(run.getId())).getCode());
        UserContext.get().setUserId(USER);
        TenantContextHolder.setTenantId(TENANT + 1);
        assertEquals(404, assertThrows(BusinessException.class, () -> inbox.getChatProgress(run.getId())).getCode());
    }

    /** 服务开放资格后仍须逐项选择。免审批跨会话生效，每轮重新执行工具，收紧策略后恢复提审。 */
    @Test
    void publicReadNeedsExplicitAgentPolicyAndStillRecordsEachExecution() {
        String code = configureMcp(true, null, true);
        long id = config.getId();
        assertEquals("ALWAYS", access.tools(id).approvals().get(code));
        assertEquals("WAITING_APPROVAL", chat(101L).getStatus());
        access.updateTools(id, new ToolUpdate(1, List.of(code), Map.of(code, "NONE")));
        for (long conversation : List.of(102L, 103L)) {
            var run = chat(conversation);
            assertEquals("SUCCEEDED", run.getStatus());
            assertNull(pending(run.getId()));
            var step = json.readTree(jdbc.queryForObject(
                    "select step_output from ai_agent_run_step where run_id=? and tool_name=?", String.class, run.getId(), code));
            assertEquals("NONE", step.path("approvalMode").asString());
            assertFalse(step.path("approved").asBoolean(true));
        }
        assertEquals(2, toolCalls.get());
        access.updateTools(id, new ToolUpdate(2, List.of(code), Map.of(code, "FIRST")));
        assertEquals("WAITING_APPROVAL", chat(103L).getStatus());
        assertEquals(2, toolCalls.get());
    }

    /** 工具重新绑定后必须重新提审，旧问题与回答只供用户查看，不能交给下一轮决策模型。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rebindDoesNotExposePreviousMcpExchangeToDecisionModel(boolean github) {
        String code = configureMcp(github, github ? "FIRST" : null);
        String question = "请读取外部工单编号 201";
        var first = runner.runStream(config, 101L, USER, "CONVERSATION", question, null, event -> {});
        var todo = pending(first.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "确认查询"));
        worker().recover();
        assertEquals("SUCCEEDED", runs.selectById(first.getId()).getStatus());

        access.updateTools(config.getId(), new ToolUpdate(1, List.of(), Map.of()));
        access.updateTools(config.getId(), new ToolUpdate(2, List.of(code),
                Map.of(code, github ? "FIRST" : "REQUIRED")));
        var retry = chat(101L);
        assertEquals("WAITING_APPROVAL", retry.getStatus());
        assertNotNull(pending(retry.getId()));
        assertEquals(1, toolCalls.get());

        var requests = ArgumentCaptor.forClass(ChatRequest.class);
        verify(llm, times(2)).chatForDecision(requests.capture(), any(), any(), any());
        String prompt = requests.getAllValues().getLast().getContent();
        var history = inbox.getRun(first.getId());
        assertEquals(question, history.getInputSummary());
        assertTrue(history.getFinalAnswer().contains("核验完成"));
        assertFalse(prompt.contains(question));
        assertFalse(prompt.contains("核验完成"));
    }

    @Test
    void firstApprovalIsScopedToOneConversationGrantAndSuccessfulCall() {
        String code = configureMcp(true, "FIRST");
        long agent = config.getId();
        var first = chat(101L);
        var todo = pending(first.getId());
        assertNotNull(todo.getApprovalScope());
        assertTrue(todo.getContent().contains("首次审批"));
        assertEquals(0, toolCalls.get());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "首次批准"));
        worker().recover();
        assertEquals(1, toolCalls.get());
        assertEquals("SUCCEEDED", chat(101L).getStatus());
        assertEquals(2, toolCalls.get());
        assertEquals("WAITING_APPROVAL", chat(102L).getStatus());
        assertEquals("WAITING_APPROVAL", start(false).getStatus());
        var caller = ToolExecutionContext.of(USER, TENANT);
        var directory = tools.interactiveRun(caller, false).forAgent(agent, null, caller, 101L);
        assertFalse(directory.requiresApproval(List.of(code)));
        assertTrue(directory.requiresApproval(List.of(code, code)));
        // 复用证据还要匹配实际运行的身份，不能只信任范围摘要。
        jdbc.update("UPDATE ai_agent_run SET user_id=? WHERE id=?", USER + 1, first.getId());
        assertTrue(directory.requiresApproval(List.of(code)));
        jdbc.update("UPDATE ai_agent_run SET user_id=? WHERE id=?", USER, first.getId());
        // 同一会话内执行失败的审批也不能成为后续凭据。
        jdbc.update("UPDATE ai_agent_run_step SET status='FAILED' WHERE run_id=? AND tool_name=?", first.getId(), code);
        assertTrue(directory.requiresApproval(List.of(code)));
        jdbc.update("UPDATE ai_agent_run_step SET status='SUCCESS' WHERE run_id=? AND tool_name=?", first.getId(), code);
        access.updateTools(agent, new ToolUpdate(1, List.of(), Map.of()));
        access.updateTools(agent, new ToolUpdate(2, List.of(code), Map.of(code, "FIRST")));
        assertThrows(BusinessException.class, () -> directory.execute(code, Map.of(), caller));
        assertEquals("WAITING_APPROVAL", chat(101L).getStatus());
        assertEquals(2, toolCalls.get());
    }

    @Test
    void rejectedFirstApprovalCannotGrantReuse() {
        String code = configureMcp(true, "FIRST");
        assertThrows(BusinessException.class, () -> access.updateTools(config.getId(),
                new ToolUpdate(1, List.of(code), Map.of(code, "NONE"))));
        var todo = pending(chat(101L).getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), false, "驳回"));
        worker().recover();
        assertEquals("WAITING_APPROVAL", chat(101L).getStatus());
        assertEquals(0, toolCalls.get());
    }

    @Test
    void githubDefaultsToEveryCallAndOldPendingApprovalCannotAuthorizeFirstMode() {
        String code = configureMcp(true, null);
        assertEquals("ALWAYS", access.tools(config.getId()).approvals().get(code));
        var todo = pending(chat(101L).getId());
        assertNull(todo.getApprovalScope());
        access.updateTools(config.getId(), new ToolUpdate(1, List.of(code), Map.of(code, "FIRST")));
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "只批准当前请求"));
        worker().recover();
        assertEquals(1, toolCalls.get());
        assertEquals("WAITING_APPROVAL", chat(101L).getStatus());
        assertEquals(1, toolCalls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"approve", "revoke", "reject"})
    void mcpRequiresExplicitBindingAndApprovalBeforeSingleReadAndSummary(String mode) {
        String code = configureMcp(false, null);
        assertThrows(BusinessException.class, () -> access.updateTools(config.getId(),
                new ToolUpdate(1, List.of(code), Map.of(code, "FIRST"))));
        var waiting = start(false);
        var todo = pending(waiting.getId());
        assertTrue(todo.getContent().contains("octocat/Hello-World"));
        assertEquals(0, toolCalls.get());
        if ("revoke".equals(mode)) access.updateTools(config.getId(), new ToolUpdate(1, List.of()));
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), !"reject".equals(mode), "确认"));
        worker().recover();
        assertEquals("SUCCEEDED", runs.selectById(waiting.getId()).getStatus());
        assertEquals(1, decisions.get());
        assertEquals("approve".equals(mode) ? 1 : 0, toolCalls.get());
        assertEquals("approve".equals(mode), prompts.stream().anyMatch(prompt -> prompt.contains("合成外部正文")));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_checkpoint WHERE run_id=? AND state LIKE '%合成外部正文%'",
                Integer.class, waiting.getId()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void approvingCannotRestoreARevokedTool(boolean teamRun) {
        stubDecisions(false);
        var waiting = start(teamRun);
        access.updateTools(config.getId(), new ToolUpdate(0, List.of()));
        var todo = pending(waiting.getId());
        transaction.executeWithoutResult(ignored -> inbox.handleTodo(todo.getId(), true, "通过"));
        worker().recover();
        assertEquals(0, toolCalls.get());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_run_step WHERE run_id=? "
                + "AND tool_name='approval_read' AND status='FAILED' AND step_output LIKE '%ACCESS_DENIED%'", Integer.class, waiting.getId()));
    }

    @Test
    void conversationToolsRecheckTheInitiatorAfterTheDirectoryIsBuilt() {
        var scope = ToolExecutionContext.of(USER, TENANT);
        var active = tools.legacyRun(scope).forAgent(config.getId(), null, scope);
        doThrow(new BusinessException(403, "入口权限已撤销")).when(actor).restore(USER, TENANT);
        assertThrows(BusinessException.class, () -> active.execute("approval_read", Map.of(), scope));
        assertEquals(0, toolCalls.get());
    }

    @Test
    void businessScopeNeedsBothResourceAndTenantGrantAndNeverLoadsPrivateDocuments() {
        long id = config.getId();
        jdbc.update("UPDATE ai_agent_config SET execution_mode='BUSINESS', tools_per_step=1, timeout_seconds=20, allowed_sources=?, allowed_tools=? WHERE id=?",
                "[\"test\"]", "[\"verify_record\",\"not_provided\"]", id);
        assertThrows(BusinessException.class, () -> access.updateKnowledge(id, new KnowledgeUpdate(0, List.of())));
        var scope = new ToolExecutionContext(USER, TENANT, "test", "sample", "11");
        var lookup = new ScopedReadTool(AgentToolDefinition.businessLookup("verify_record", "核对记录", "test", "本次资源"),
                scope, () -> new AgentToolOutput(Map.of("total", 1), 1, "核对完成"));
        var bound = tools.businessRun(List.of(lookup));
        access.updateTools(id, new ToolUpdate(0, List.of("not_provided")));
        assertTrue(bound.forAgent(id, null, scope).availableTools(null).isEmpty());
        access.updateTools(id, new ToolUpdate(1, List.of("verify_record", "not_provided")));
        var directory = bound.forAgent(id, null, scope);
        assertEquals(1, directory.availableTools(null).size());
        assertEquals(0, directory.documentCount());
        assertEquals(AgentToolDefinition.Risk.RESTRICTED, directory.risk("verify_record"));
        assertEquals(1, ((AgentToolOutput) directory.execute("verify_record", Map.of(), scope)).value());
        access.updateTools(id, new ToolUpdate(2, List.of()));
        assertEquals(403, assertThrows(BusinessException.class, () -> directory.execute("verify_record", Map.of(), scope)).getCode());
    }

    private void stubSearch(String keyword, boolean approve) {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            String prompt = inv.<ChatRequest>getArgument(0).getContent();
            prompts.add(prompt);
            if (prompt.contains("团队专家清单")) {
                if (supervisorCalls.incrementAndGet() == 1) {
                    return response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"approval-test\",\"task\":\"核验\"}]}");
                }
                return response("{\"action\":\"final\",\"answer\":\"团队完成\"}");
            }
            int step = decisions.incrementAndGet();
            if (step == 1) return response("""
                    {"action":"tool","calls":[{"tool":"document_search","args":{"keyword":"%s"}}]}
                    """.formatted(keyword));
            if (step == 2 && approve) return response("""
                    {"action":"tool","calls":[{"tool":"approval_read","args":{}}]}
                    """);
            return response("{\"action\":\"final\",\"answer\":\"核验完成 [D6:content:3-4]\"}");
        });
    }

    private AgentApprovalResumer worker() {
        var notifications = mock(NotificationService.class);
        return new AgentApprovalResumer(queue, runner, new AgentRunEventBridge(notifications, json), runs, notifications, actor, Runnable::run);
    }

    private AiAgentRun start(boolean teamRun) {
        return start(teamRun, null);
    }

    private AiAgentRun start(boolean teamRun, Selection choice) {
        return teamRun ? runner.runTeamStream(team, null, USER, "CONVERSATION", "检查记录", null, event -> {}, choice)
                : runner.runStream(config, null, USER, "CONVERSATION", "检查记录", null, event -> {}, choice);
    }

    private AiAgentTodo pending(Long runId) {
        return todos.selectOne(new LambdaQueryWrapper<AiAgentTodo>().eq(AiAgentTodo::getRunId, runId)
                .eq(AiAgentTodo::getStatus, AiAgentTodo.STATUS_PENDING));
    }

    private void expireLease(Long todoId) {
        jdbc.update("UPDATE ai_agent_approval_resume SET lease_expire_time = TIMESTAMPADD(SECOND, -1, CURRENT_TIMESTAMP) WHERE todo_id = ?", todoId);
    }

    private void stubDecisions(boolean twice) {
        when(llm.chatForDecision(any(), any(), any(), any())).thenAnswer(inv -> {
            ChatRequest request = inv.getArgument(0);
            prompts.add(request.getContent());
            if (request.getContent().contains("团队专家清单")) {
                if (supervisorCalls.incrementAndGet() == 1) {
                    return response("{\"action\":\"dispatch\",\"calls\":[{\"agent\":\"approval-test\",\"task\":\"核验\"}]}");
                }
                return response("{\"action\":\"final\",\"answer\":\"团队完成\"}");
            }
            int step = decisions.incrementAndGet();
            if (step == 1 || (step == 2 && twice)) {
                return response("{\"action\":\"tool\",\"calls\":[{\"tool\":\"approval_read\",\"args\":{}}]}");
            }
            return response("{\"action\":\"final\",\"answer\":\"核验完成\"}");
        });
    }

    private static ChatResponse response(String value) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(value);
        return response;
    }

    private final class TestTool implements AgentTool {
        @Override
        public AgentToolDefinition definition() {
            return new AgentToolDefinition("approval_read", "审批后读取", "test", AgentToolDefinition.Scope.CONVERSATION,
                    Effect.READ, true, "读取合成测试记录",
                    AgentToolDefinition.objectSchema(Map.of("query", Map.of("type", "string"))));
        }

        @Override
        public Object execute(Map<String, Object> args) {
            assertEquals(TENANT, TenantContextHolder.getTenantId());
            int attempt = toolCalls.incrementAndGet();
            if (failReadOnce.compareAndSet(true, false)) throw new BusinessException(504, "模拟只读查询超时");
            return "已核验结果 " + attempt;
        }
    }
}
