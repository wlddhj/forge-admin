package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.permission.DeptDataPermissionRule;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.mybatis.permission.DataPermissionRuleFactoryImpl;
import com.forge.framework.mybatis.permission.DataPermissionRuleHandler;
import com.forge.framework.tenant.config.TenantAutoConfiguration;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.application.ApplicationCatalog;
import com.forge.modules.ai.agent.assistant.AssistantService;
import com.forge.modules.ai.agent.memory.MemoryRecall;
import com.forge.modules.ai.agent.memory.MemoryService;
import com.forge.modules.ai.agent.memory.PreferenceExtractor;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.api.model.AiTextRequest;
import com.forge.modules.ai.api.model.AiTextResult;
import com.forge.modules.ai.api.model.AiTextRuntime;
import com.forge.modules.ai.config.AiSharedConfigAccess;
import com.forge.modules.ai.controller.admin.AiMemoryController;
import com.forge.modules.ai.dto.agent.AssistantDtos.Change;
import com.forge.modules.ai.dto.agent.AssistantDtos.Reset;
import com.forge.modules.ai.dto.agent.AssistantDtos.Selection;
import com.forge.modules.ai.dto.agent.MemoryDtos.Save;
import com.forge.modules.ai.dto.agent.MemoryDtos.Setting;
import com.forge.modules.ai.dto.agent.MemoryDtos.Suggestion;
import com.forge.modules.ai.dto.agent.MemoryDtos.Toggle;
import com.forge.modules.ai.dto.request.SqlWhitelistRequest;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiSqlWhitelist;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAssistantMapper;
import com.forge.modules.ai.mapper.AiMemoryMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.mapper.AiSqlWhitelistMapper;
import com.forge.modules.ai.service.impl.AiSqlWhitelistServiceImpl;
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

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 通过真实租户拦截器、方法鉴权和事务核对记忆可见范围，模拟用户目录的实时权限。 */
class MemoryIntegrationTest {
    private static final String PERSONAL = "PERSONAL";
    private static final String TENANT = "TENANT";
    private static final String USE = "ai:memory:use";
    private static final String PUBLISH = "ai:memory:publish";
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private AiMemoryController api;
    private MemoryRecall recall;
    private AssistantService assistant;
    private static final String[] PERSONAL_ACCESS = {"ai:assistant:query", "ai:experience:submit",
            "ai:chat:query", "ai:chat:create", "ai:agent:run", "ai:agent:query", USE};
    private final AiTextRuntime runtime = mock(AiTextRuntime.class);
    private boolean revoked;

    @BeforeEach
    void setUp() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-memory-h2.sql"), new ClassPathResource("ai-experience-h2.sql"),
                new ClassPathResource("ai-assistant-h2.sql")).execute(data);
        jdbc = new JdbcTemplate(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var tenants = new TenantProperties();
        tenants.setIgnoreTables(Set.of());
        // 使用应用的完整拦截器链。只装租户插件会漏掉首次写入时 SQL 与映射命令类型不一致的问题。
        var rules = new DataPermissionRuleFactoryImpl(List.of(new DeptDataPermissionRule(tenants)));
        var mybatis = new MybatisPlusConfig(new DataPermissionRuleHandler(rules));
        var plugin = mybatis.mybatisPlusInterceptor();
        new TenantAutoConfiguration().tenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants), plugin);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(mybatis.metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiMemoryMapper.xml"),
                new ClassPathResource("mapper/ai/AiAssistantMapper.xml"),
                new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        var mapper = session.getMapper(AiMemoryMapper.class);
        var actor = mock(AgentTaskActor.class);
        doAnswer(inv -> {
            login(inv.getArgument(0), inv.getArgument(1), revoked ? new String[]{"ai:chat:create", "ai:agent:run"} : PERSONAL_ACCESS);
            return null;
        }).when(actor).restore(anyLong(), anyLong());
        recall = managed(new MemoryRecall(mapper, actor, tenants, session.getMapper(AiAssistantMapper.class)));
        var service = managed(new MemoryService(tenants, mapper, session.getMapper(AiAgentRunMapper.class),
                new PreferenceExtractor(runtime)));
        assistant = managed(new AssistantService(tenants, session.getMapper(AiAssistantMapper.class),
                mock(ApplicationCatalog.class), mock(AiModelConfigMapper.class), service, mapper));
        var controller = new ProxyFactory(new AiMemoryController(service));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiMemoryController) controller.getProxy();
        login(71, 7, USE, "ai:agent:run");
    }

    private <T> T managed(T service) {
        var proxy = new ProxyFactory(service);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        @SuppressWarnings("unchecked") T result = (T) proxy.getProxy();
        return result;
    }

    private void login(long id, long tenant, String... permissions) {
        TenantContextHolder.setTenantId(tenant);
        var context = new UserContext();
        context.setTenantId(tenant);
        context.setUserId(id);
        UserContext.set(context);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("测试", null, permissions));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
    }

    private Save save(String content, String keyword, int revision) {
        return new Save(content, keyword, 30, null, null, revision, true);
    }

    private AiAgentRun run(long id) {
        var run = new AiAgentRun();
        run.setTenantId(TenantContextHolder.getTenantId());
        run.setId(id);
        run.setUserId(UserContext.getCurrentUserId());
        run.setTriggerType("CONVERSATION");
        run.setInputSummary("检查项目ABC");
        return run;
    }

    @Test
    void sqlDirectoryCannotExposePrivateTablesEvenWhenPreviouslyWhitelisted() {
        var mapper = mock(AiSqlWhitelistMapper.class);
        var service = new AiSqlWhitelistServiceImpl(mock(AiSharedConfigAccess.class), mapper);
        var rows = List.of("AI_MEMORY", "`ai_memory_setting`", "app.ai_memory_audit", "app.`AI_EXPERIENCE`",
                "ai_assistant_setting", "ai_assistant_method_use", "ai_mcp_setting", "ai_mcp_call", "ai_mcp_service",
                "ai_personal_method", "ai_experience_contribution", "ai_experience_copy", "ai_application_preference", "ai_task_event",
                "ai_evaluation_set", "ai_evaluation_batch", "ai_evaluation_item",
                "ai_cost_call", "app.AI_COST_PERIOD", "ai_cost_budget", "business_report")
                .stream().map(name -> {
                    var row = new AiSqlWhitelist();
                    row.setTableName(name);
                    return row;
                }).toList();
        when(mapper.selectList(any())).thenReturn(rows);
        assertEquals(List.of("business_report"), service.getEnabledTables().stream().map(AiSqlWhitelist::getTableName).toList());
        for (var row : rows.subList(0, rows.size() - 1)) {
            var input = new SqlWhitelistRequest();
            input.setTableName(row.getTableName());
            input.setEnabled(1);
            assertThrows(BusinessException.class, () -> service.add(input));
        }
    }

    @Test
    void defaultsOffRequiresConfirmationAndSeparatesTenantPublication() {
        assertEquals(new Setting(false, 0), api.setting().getData());
        assertThrows(BusinessException.class, () -> api.create(PERSONAL, new Save("偏好", "", 1, null, null, 0, false)));
        assertThrows(AccessDeniedException.class, () -> api.create(TENANT, save("项目名", "项目", 0)));
        api.create(PERSONAL, save("需要简明回答", "", 0));
        var before = run(1);
        recall.register(before);
        assertEquals("", recall.agent(before).get());
        assertEquals(new Setting(true, 1), api.toggle(new Toggle(true, 0)).getData());
        assertThrows(BusinessException.class, () -> api.toggle(new Toggle(false, 0)));
        assertEquals("", recall.agent(before).get());
        var next = run(2);
        recall.register(next);
        assertTrue(recall.agent(next).get().contains("需要简明回答"));
        assertEquals(new Setting(false, 2), api.toggle(new Toggle(false, 1)).getData());
        assertEquals("", recall.agent(next).get());
        api.toggle(new Toggle(true, 2));
        assertEquals("", recall.agent(next).get());
        assertEquals("ENABLE", api.history(1, 20).getData().getList().getFirst().actionType());
        assertEquals(5L, api.history(1, 20).getData().getTotal());
    }

    @Test
    void personalContentIsNeverSharedEvenWithPublisherOrLegacyAdministrator() {
        long id = api.create(PERSONAL, save("私人内容", null, 0)).getData();
        login(72, 7, USE, PUBLISH);
        UserContext.get().setAccountType(1);
        assertEquals(0, api.list(PERSONAL, 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> api.update(PERSONAL, id, save("覆盖", "", 1)));
        assertThrows(BusinessException.class, () -> api.remove(TENANT, id, 1));
        assertThrows(BusinessException.class, () -> api.remove(PERSONAL, id, 1));
        assertEquals(0, api.history(1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> api.create(TENANT, save("项目名", "", 0)));
        api.create(TENANT, save("项目代号青松", "abc", 0));
        api.create(TENANT, save("其他部门事实", "采购", 0));
        login(71, 7, USE);
        api.toggle(new Toggle(true, 0));
        var shared = run(11);
        recall.register(shared);
        String ref = recall.agent(shared).get();
        assertTrue(ref.contains("私人内容") && ref.contains("项目代号青松"));
        assertFalse(ref.contains("其他部门事实"));
        assertEquals(2, api.list(TENANT, 1, 20).getData().getTotal());
        login(71, 8, USE, PUBLISH);
        assertEquals(0, api.list(TENANT, 1, 20).getData().getTotal());
        assertEquals(0, api.list(PERSONAL, 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> api.remove(PERSONAL, id, 1));
        assertEquals(new Setting(false, 0), api.setting().getData());
        assertNull(recall.agent(shared));
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> api.list(TENANT, 1, 20));
    }

    @Test
    void staleCorrectionsCannotRestoreDeletedDataOrChangeExistingPrompts() {
        api.toggle(new Toggle(true, 0));
        long id = api.create(PERSONAL, save("原文", "检查", 0)).getData();
        var old = run(5);
        recall.register(old);
        assertTrue(recall.agent(old).get().contains("原文"));
        api.update(PERSONAL, id, save("新文", "项目", 1));
        assertEquals("", recall.agent(old).get());
        assertThrows(BusinessException.class, () -> api.remove(PERSONAL, id, 1));
        assertThrows(BusinessException.class, () -> api.update(PERSONAL, id, save("迟到", "", 1)));
        var current = run(6);
        recall.register(current);
        assertTrue(recall.agent(current).get().contains("新文"));
        api.remove(PERSONAL, id, 2);
        assertEquals("", recall.agent(current).get());
        assertEquals(0, api.list(PERSONAL, 1, 20).getData().getTotal());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_memory WHERE deleted=1 AND content='' AND keyword=''", Integer.class));
        assertEquals(Set.of(5L, 6L), recall.referenced(List.of(5L, 6L, 7L), true));
        assertFalse(api.history(1, 20).getData().getList().toString().contains("原文"));
    }

    @Test
    void suggestionUsesOnlySelectedTurnOutsideTransactionAndNeverGrantsConsent() {
        jdbc.update("INSERT INTO ai_agent_run(id,team_id,user_id,tenant_id,status,input_summary,final_answer) VALUES "
                + "(1,11,71,7,'SUCCEEDED','网站分析时请给出依据','这是个单页应用'),"
                + "(2,11,71,7,'SUCCEEDED','其他问题','其他回答')");
        when(runtime.generate(any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            AiTextRequest request = call.getArgument(0);
            assertTrue(request.jsonObject());
            assertEquals("ai.memory.suggest", request.source());
            assertTrue(request.input().contains("网站分析时请给出依据"));
            assertTrue(request.input().contains("这是个单页应用"));
            assertFalse(request.input().contains("其他"));
            return new AiTextResult(AiTextResult.Status.SUCCESS,
                    "{\"content\":\" 分析网站时给出依据 \",\"keyword\":\"网站\"}", 1L, "model", "test", 12, 8, null);
        });
        var result = tx.execute(status -> api.suggest(1).getData());
        assertEquals(new Suggestion("分析网站时给出依据", "网站"), result);
        assertEquals(0, api.list(PERSONAL, 1, 20).getData().getTotal());
        assertEquals(0, api.history(1, 20).getData().getTotal());
        assertEquals(new Setting(false, 0), api.setting().getData());
        var edited = new Save("先说明网站用途，再列依据", "网站", 30, 1L, null, 0, true);
        api.create(PERSONAL, edited);
        assertEquals(edited.content(), api.list(PERSONAL, 1, 20).getData().getList().getFirst().content());
        jdbc.update("UPDATE ai_agent_run SET deleted=1 WHERE id=1");
        assertThrows(BusinessException.class, () -> api.create(PERSONAL, edited));
        assertThrows(BusinessException.class, () -> api.suggest(1));
    }

    @Test
    void onlyOwnSuccessfulConversationCanBeConfirmedAsSource() {
        jdbc.update("INSERT INTO ai_agent_run(id,user_id,tenant_id,trigger_type,status) VALUES "
                + "(1,71,7,'CONVERSATION','SUCCEEDED'),(2,72,7,'CONVERSATION','SUCCEEDED'),"
                + "(3,71,8,'CONVERSATION','SUCCEEDED'),(4,71,7,'BUSINESS','SUCCEEDED'),(5,71,7,'CONVERSATION','FAILED')");
        for (long source = 2; source <= 5; source++) {
            var bad = new Save("无效来源", "", 10, source, null, 0, true);
            assertThrows(BusinessException.class, () -> api.create(PERSONAL, bad));
            assertThrows(BusinessException.class, () -> api.suggest(bad.sourceRunId()));
        }
        login(71, 7, USE);
        assertThrows(AccessDeniedException.class, () -> api.suggest(1));
        login(71, 7, "ai:agent:run");
        assertThrows(AccessDeniedException.class, () -> api.suggest(1));
        verifyNoInteractions(runtime);
        login(71, 7, USE, "ai:agent:run");
        var valid = new Save("自己确认的内容", "项目", 10, 1L, null, 0, true);
        api.create(PERSONAL, valid);
        assertEquals(1L, api.list(PERSONAL, 1, 20).getData().getList().getFirst().sourceRunId());
        login(71, 7, USE, PUBLISH, "ai:agent:run");
        assertThrows(BusinessException.class, () -> api.create(TENANT, valid));
    }

    /** 同会话存在交错提交和另一轮相邻消息，只有父消息编号可定位本轮问题。 */
    private void chatReplies() {
        login(71, 7, USE, "ai:chat:query", "ai:chat:create");
        jdbc.update("INSERT INTO ai_chat_conversation(conversation_id,tenant_id,user_id) VALUES "
                + "('mine',7,71),('other',7,72),('tenant8',8,71)");
        jdbc.update("""
                INSERT INTO ai_chat_message(id,message_id,conversation_id,tenant_id,role,content,parent_message_id,status)
                VALUES (1,'question','mine',7,'user','请按表格展示统计结果',NULL,1),
                       (2,'nearby','mine',7,'user','相邻问题',NULL,1),
                       (3,'answer','mine',7,'assistant','已汇总为表格','question',1),
                       (4,'failed','mine',7,'assistant','失败','question',0),
                       (5,'waiting','mine',7,'assistant','待完成','question',2),
                       (6,'foreign','other',7,'user','他人问题',NULL,1),
                       (7,'foreign-reply','other',7,'assistant','他人回答','foreign',1),
                       (8,'mixed','mine',7,'assistant','跨会话父消息','foreign',1),
                       (9,'legacy','mine',7,'assistant','旧回复',NULL,1),
                       (10,'tenant-q','tenant8',8,'user','另一租户问题',NULL,1),
                       (11,'tenant-r','tenant8',8,'assistant','另一租户回复','tenant-q',1),
                       (12,'blank','mine',7,'assistant',' ','question',1),
                       (13,'wrong-role','mine',7,'assistant','错误角色','answer',1)
                """);
        jdbc.update("UPDATE ai_chat_message SET reasoning_content='不应发送的思考' WHERE id=3");
    }

    @Test
    void chatSuggestionUsesExactParentAndPreservesReplySourceUntilRemoval() {
        chatReplies();
        when(runtime.generate(any())).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            AiTextRequest request = call.getArgument(0);
            assertTrue(request.input().contains("请按表格展示统计结果"));
            assertTrue(request.input().contains("已汇总为表格"));
            assertFalse(request.input().contains("相邻问题") || request.input().contains("思考"));
            return new AiTextResult(AiTextResult.Status.SUCCESS,
                    "{\"content\":\"统计时使用表格\",\"keyword\":\"统计\"}", 1L, "model", "test", 12, 8, null);
        });
        var draft = tx.execute(status -> api.suggestReply(3).getData());
        assertEquals(new Suggestion("统计时使用表格", "统计"), draft);
        assertEquals(0, api.history(1, 20).getData().getTotal());
        var edited = new Save("使用对照表", "统计", 20, null, 3L, 0, true);
        long id = api.create(PERSONAL, edited).getData();
        var entry = api.list(PERSONAL, 1, 20).getData().getList().getFirst();
        assertEquals(edited.content(), entry.content());
        assertEquals(3L, entry.sourceReplyId());
        assertNull(entry.sourceRunId());
        assertEquals(3L, api.history(1, 20).getData().getList().getFirst().replyId());
        assertTrue(recall.referenced(List.of(3L), false).isEmpty());
        assertThrows(BusinessException.class, () -> api.update(PERSONAL, id, edited));
        jdbc.update("UPDATE ai_chat_conversation SET deleted=1 WHERE conversation_id='mine'");
        assertThrows(BusinessException.class, () -> api.suggestReply(3));
        assertThrows(BusinessException.class, () -> api.create(PERSONAL, edited));
        api.update(PERSONAL, id, save("统计先列汇总", "统计", 1));
        assertEquals(3L, api.history(1, 20).getData().getList().getFirst().replyId());
        api.remove(PERSONAL, id, 2);
        assertNull(jdbc.queryForObject("SELECT source_reply_id FROM ai_memory WHERE id=?", Long.class, id));
    }

    @Test
    void rejectUnrelatedOrIncompleteChatTurnsAndRecheckAccessOnSave() {
        chatReplies();
        for (long reply : List.of(1L, 4L, 5L, 7L, 8L, 9L, 11L, 12L, 13L, 99L)) {
            assertEquals(404, assertThrows(BusinessException.class, () -> api.suggestReply(reply)).getCode());
            var invalid = new Save("偏好", "", 30, null, reply, 0, true);
            assertThrows(BusinessException.class, () -> api.create(PERSONAL, invalid));
        }
        var valid = new Save("偏好", "统计", 30, null, 3L, 0, true);
        login(71, 7, USE, PUBLISH, "ai:chat:query", "ai:chat:create", "ai:agent:run");
        assertThrows(BusinessException.class, () -> api.create(TENANT, valid));
        assertThrows(BusinessException.class, () -> api.create(PERSONAL, new Save("偏好", "", 30, 3L, 3L, 0, true)));
        for (String authority : List.of("ai:chat:query", "ai:chat:create", "ai:agent:run")) {
            login(71, 7, USE, authority);
            assertThrows(AccessDeniedException.class, () -> api.suggestReply(3));
            assertThrows(BusinessException.class, () -> api.create(PERSONAL, valid));
        }
        login(71, 7, "ai:chat:query", "ai:chat:create");
        assertThrows(AccessDeniedException.class, () -> api.suggestReply(3));
        verifyNoInteractions(runtime);
    }

    private void personalMethod() {
        login(71, 7, PERSONAL_ACCESS);
        jdbc.update("""
                INSERT INTO ai_personal_method(id,tenant_id,user_id,run_id,title,description,instructions,fingerprint)
                VALUES (19,7,71,77,'汇总','按组','先列分组再列差异','test')
                """);
    }

    @Test
    void onlyOneTurnUsesTheSelectedMethodWithoutRequiringMemoryAndCrossOwnerIsDenied() {
        chatReplies();
        personalMethod();
        var choice = new Selection(19L, 0);
        login(71, 7, USE, "ai:chat:create");
        assertThrows(BusinessException.class, () -> recall.chat(71L, 71L, 3L, "", 5000, choice));
        login(71, 7, PERSONAL_ACCESS);
        assertThrows(BusinessException.class, () -> recall.chat(72L, 71L, 3L, "", 5000, choice));
        assertThrows(BusinessException.class, () -> recall.chat(71L, 71L, 3L, "", 2, choice));
        var turn = recall.chat(71L, 71L, 3L, "", 5000, choice);
        assertTrue(turn.get().contains("先列分组再列差异"));
        assertEquals("汇总", assistant.turn(null, 3L).method().title());
        assertNull(recall.chat(71L, 71L, 4L, "", 5000));
        assertThrows(BusinessException.class, () -> assistant.turn(3L, 3L));
        assertThrows(BusinessException.class, () -> assistant.turn(null, 1L));
        assertThrows(BusinessException.class, () -> assistant.turn(null, 7L));
        login(72, 7, PERSONAL_ACCESS);
        assertThrows(BusinessException.class, () -> assistant.turn(null, 3L));
        assertThrows(BusinessException.class, () -> recall.chat(72L, 72L, 7L, "", 5000, choice));
        login(71, 8, PERSONAL_ACCESS);
        assertThrows(BusinessException.class, () -> recall.chat(71L, 71L, 11L, "", 5000, choice));
        login(71, 7, PERSONAL_ACCESS);
        revoked = true;
        assertEquals("", turn.get());
        revoked = false;
        jdbc.update("UPDATE ai_personal_method SET deleted=id WHERE id=19");
        assertEquals("", turn.get());
        assertNull(assistant.turn(null, 3L).method());
        assertTrue(recall.referenced(List.of(3L), false).contains(3L));
    }

    @Test
    void firstAssistantResetCreatesBothSettingsAndSubsequentWritesRequireTheCurrentRevisions() {
        login(71, 7, PERSONAL_ACCESS);
        assistant.reset(new Reset(0, 0));
        var initial = assistant.profile();
        assertEquals(1, initial.revision());
        assertEquals(1, initial.methodEpoch());
        assertEquals(new Setting(false, 1), initial.memory());
        assertEquals("DISABLE", api.history(1, 20).getData().getList().getFirst().actionType());

        assertThrows(BusinessException.class, () -> assistant.reset(new Reset(0, 0)));
        assertEquals(new Setting(true, 2), api.toggle(new Toggle(true, 1)).getData());
        assertThrows(BusinessException.class, () -> assistant.reset(new Reset(1, 1)));
        assertEquals(1, assistant.profile().methodEpoch());
        assertEquals(new Setting(true, 2), api.setting().getData());
        assistant.reset(new Reset(1, 2));
        assertEquals(new Setting(false, 3), api.setting().getData());
        assertEquals(2, assistant.profile().methodEpoch());
        assertEquals(3L, api.history(1, 20).getData().getTotal());
    }

    @Test
    void resetInvalidatesOldSelectionAndApprovalWithoutDeletingPersonalDataOrRun() {
        personalMethod();
        api.toggle(new Toggle(true, 0));
        api.create(PERSONAL, save("先列结论", "", 0));
        jdbc.update("INSERT INTO ai_agent_run(id,user_id,tenant_id,trigger_type,status) VALUES "
                + "(91,71,7,'CONVERSATION','WAITING_APPROVAL')");
        var run = run(91);
        var choice = new Selection(19L, 0);
        recall.register(run, choice);
        var existing = recall.agent(run);
        assertTrue(existing.get().contains("先列分组再列差异"));
        assertEquals("先列结论", assistant.turn(91L, null).memories().getFirst().content());
        // 模拟另一页已操作召回开关，过期版本必须让整个重置回滚。
        assertThrows(BusinessException.class, () -> assistant.reset(new Reset(0, 0)));
        assertEquals(0, assistant.profile().revision());
        assertTrue(existing.get().contains("先列结论"));
        assistant.reset(new Reset(0, 1));
        assertEquals("", existing.get());
        assertEquals("", recall.agent(run).get());
        assertNull(assistant.turn(91L, null).method());
        assertTrue(assistant.turn(91L, null).memories().isEmpty());
        assertTrue(recall.referenced(List.of(91L), true).contains(91L));
        assertFalse(api.setting().getData().enabled());
        assertEquals(1, api.list(PERSONAL, 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> recall.register(run(92), choice));
        assertThrows(BusinessException.class, () -> assistant.change(new Change(null, 0)));
        recall.register(run(92), new Selection(19L, 1));
        assertTrue(recall.agent(run(92)).get().contains("先列分组再列差异"));
        for (String kind : List.of("BOT", "SCHEDULED", "MANUAL", "BUSINESS")) {
            var task = run(93);
            task.setTriggerType(kind);
            recall.register(task, choice);
            assertNull(recall.agent(task));
        }
        assertTrue(recall.referenced(List.of(93L), true).isEmpty());
    }

    @Test
    void chatChecksOwnerBudgetAndPermissionsAgainAtSubscription() {
        api.toggle(new Toggle(true, 0));
        long id = api.create(PERSONAL, save("偏好简洁", "", 0)).getData();
        assertNull(recall.chat(72L, 71L, 1L, "", 5000));
        assertNull(recall.chat(71L, 71L, 2L, "", 1));
        var pending = recall.chat(71L, 71L, 3L, "", 5000);
        assertTrue(pending.get().contains("偏好简洁"));
        revoked = true;
        assertEquals("", pending.get());
        revoked = false;
        // H2 的 DATETIME 对毫秒四舍五入，用上一秒模拟订阅前到期。
        jdbc.update("UPDATE ai_memory SET expire_time=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP) WHERE id=?", id);
        assertEquals("", pending.get());
        assertTrue(api.list(PERSONAL, 1, 20).getData().getList().getFirst().expired());
        assertNull(recall.chat(71L, 71L, 4L, "", 5000));
        assertEquals(Set.of(3L), recall.referenced(List.of(1L, 2L, 3L, 4L), false));
    }

    @Test
    void automaticWorkNeverReadsPreferencesAndMatchingIsBounded() {
        api.toggle(new Toggle(true, 0));
        for (int n = 0; n < 5; n++) api.create(PERSONAL, save("偏好" + n, "", 0));
        api.create(PERSONAL, save("精确命中", "ABC", 0));
        for (String type : List.of("SCHEDULED", "MANUAL", "BUSINESS")) {
            var task = run(91);
            task.setTriggerType(type);
            recall.register(task);
            assertNull(recall.agent(task));
        }
        var chat = run(92);
        recall.register(chat);
        String result = recall.agent(chat).get();
        assertTrue(result.contains("精确命中") && result.contains("偏好4") && result.contains("偏好3"));
        assertFalse(result.contains("偏好2"));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM ai_memory_audit WHERE action_type='RECALL'", Integer.class));
    }

    @Test
    void recordsAndConsentRollbackTogetherAndUserCannotBypassUsePermission() {
        tx.executeWithoutResult(status -> {
            api.toggle(new Toggle(true, 0));
            api.create(PERSONAL, save("未提交", null, 0));
            status.setRollbackOnly();
        });
        assertEquals(new Setting(false, 0), api.setting().getData());
        assertEquals(0, api.history(1, 20).getData().getTotal());
        assertEquals(0, api.list(PERSONAL, 1, 20).getData().getTotal());
        login(71, 7, PUBLISH);
        assertThrows(AccessDeniedException.class, () -> api.create(TENANT, save("共享", "关键词", 0)));
        assertThrows(AccessDeniedException.class, api::setting);
    }
}
