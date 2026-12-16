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
import com.forge.framework.web.websocket.NotificationService;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.SupervisorTeamGraph;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentApprovalResumer;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRunLifecycle;
import com.forge.modules.ai.agent.kernel.AgentRunEventBridge;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.agent.tools.AgentTool;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentToolDefinition;
import com.forge.modules.ai.api.agent.AgentToolDefinition.Effect;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiAgentConfig;
import com.forge.modules.ai.entity.AiAgentCheckpoint;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeam;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiAgentTodo;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentCheckpointMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 真实审批事务、数据库队列及 LangGraph4j 检查点，模拟在不同位置重启。 */
class AgentApprovalRecoveryIntegrationTest {
    private static final long TENANT = 7L;
    private static final long USER = 71L;
    private final JsonMapper json = JsonMapper.builder().build();
    private final LlmClient llm = mock(LlmClient.class);
    private final AgentTaskActor actor = mock(AgentTaskActor.class);
    private final AtomicInteger toolCalls = new AtomicInteger();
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
    private AiAgentRunServiceImpl inbox;
    private AiAgentConfig config;
    private AiAgentTeam team;
    private AiAgentTeamMember member;
    private String failingNode;
    private final AtomicBoolean failCheckpointOnce = new AtomicBoolean();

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
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(data);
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
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentApprovalResumeMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentCheckpointMapper.xml"), new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        session.getConfiguration().addMapper(AiSkillVersionMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillVersionMapper.class);
        session.getConfiguration().addMapper(AiSkillGrantMapper.class);
        session.getConfiguration().addMapper(AiTenantSkillBindingMapper.class);
        var platformVersions = session.getMapper(AiSkillVersionMapper.class);
        var tenantCatalog = new TenantSkillCatalog(platformVersions, session.getMapper(AiTenantSkillVersionMapper.class),
                session.getMapper(AiSkillGrantMapper.class), session.getMapper(AiTenantSkillBindingMapper.class), tenants, json);
        for (Class<?> type : List.of(AiAgentRunStepMapper.class, AiAgentTodoMapper.class, AiAgentConfigMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        var configs = session.getMapper(AiAgentConfigMapper.class);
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
        inbox = new AiAgentRunServiceImpl(runs, steps, todos, null, null, queue, null, tenants);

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
        member.setAgentId(config.getId());
        member.setMemberRole("只读核验");
        member.setMaxSteps(6);

        var teams = mock(AiAgentTeamMapper.class);
        when(teams.selectById(5L)).thenReturn(team);
        var members = mock(AiAgentTeamMemberMapper.class);
        when(members.selectList(any())).thenReturn(List.of(member));
        runner = new AgentGraphRunner(new AgentGraphRegistry(List.of(conversation, teamGraph)),
                new ToolRegistry(List.of(new TestTool())), props, null, configs, runs, steps, todos, restartableSaver,
                models, teams, members, json, null, new AiModelResolver(models, module), new AgentRunLifecycle(runs, todos, transaction),
                new AgentSkillCatalog(platformVersions, tenantCatalog));
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        UserContext.clear();
        TenantContextHolder.clear();
        if (jdbc != null) jdbc.execute("SHUTDOWN");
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
        assertNull(resumeRows.selectById(todo.getId()));
        assertEquals(0, toolCalls.get());
    }

    private AgentApprovalResumer worker() {
        var notifications = mock(NotificationService.class);
        return new AgentApprovalResumer(queue, runner, new AgentRunEventBridge(notifications, json), runs, notifications, actor, Runnable::run);
    }

    private AiAgentRun start(boolean teamRun) {
        return teamRun ? runner.runTeamStream(team, null, USER, "CONVERSATION", "检查记录", null, event -> {})
                : runner.runStream(config, null, USER, "CONVERSATION", "检查记录", null, event -> {});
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
                    Effect.READ, true, "读取合成测试记录", AgentToolDefinition.objectSchema(Map.of()));
        }

        @Override
        public Object execute(Map<String, Object> args) {
            assertEquals(TENANT, TenantContextHolder.getTenantId());
            return "已核验结果 " + toolCalls.incrementAndGet();
        }
    }
}
