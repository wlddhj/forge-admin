package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.controller.admin.AiSkillController;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiSkillAuditMapper;
import com.forge.modules.ai.mapper.AiSkillMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiUsageRecorder;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import com.forge.modules.ai.service.impl.AiSkillServiceImpl;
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
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 使用真实租户拦截器、独立 H2 和事务代理，模型仅返回虚构样例。 */
class SkillCenterIntegrationTest {
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> prompts = new ArrayList<>();
    private boolean invalid;
    private Runnable onFirstCall = () -> {};
    private TransactionTemplate tx;
    private JdbcTemplate db;
    private AiSkillServiceImpl service;
    private AiAgentConfigServiceImpl configs;
    private AgentSkillCatalog catalog;

    @BeforeEach
    void setup() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(data);
        db = new JdbcTemplate(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_agent_config", "ai_skill", "ai_skill_version", "ai_skill_audit"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(new MybatisPlusConfig(null).metaObjectHandler()));
        factory.setPlugins(plugin);
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> type : List.of(AiSkillMapper.class, AiSkillVersionMapper.class, AiSkillAuditMapper.class,
                AiAgentConfigMapper.class, AiAgentTodoMapper.class, AiAgentOperationMapper.class, AiAgentApprovalResumeMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var versions = session.getMapper(AiSkillVersionMapper.class);
        catalog = new AgentSkillCatalog(versions);
        var agents = session.getMapper(AiAgentConfigMapper.class);
        configs = managed(new AiAgentConfigServiceImpl(agents, json, tenants, mock(AgentCatalog.class), catalog));
        var model = new AiModelConfig();
        model.setId(11L);
        model.setModelName("验收模型");
        var models = mock(AiModelResolver.class);
        when(models.resolveDefault()).thenReturn(model);
        when(models.forFastResponse(model)).thenReturn(model);
        when(models.withOutputTokenLimit(model, 512)).thenReturn(model);
        var llm = mock(LlmClient.class);
        when(llm.chatForDecision(any(), eq(model), any(), any(), any(Duration.class))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            ChatRequest request = call.getArgument(0);
            prompts.add(request.getMessages().getFirst().getContent());
            if (prompts.size() == 1) onFirstCall.run();
            var result = new ChatResponse();
            result.setSuccess(true);
            result.setInputTokens(21);
            result.setOutputTokens(15);
            result.setContent("{\"summary\":\"待确认\",\"next\":\"核对记录\"}" + (invalid ? " {}" : ""));
            return result;
        });
        var impact = managed(new SkillImpactTracker(agents, session.getMapper(AiAgentRunMapper.class),
                session.getMapper(AiAgentTodoMapper.class), session.getMapper(AiAgentOperationMapper.class),
                session.getMapper(AiAgentApprovalResumeMapper.class), json));
        service = managed(new AiSkillServiceImpl(session.getMapper(AiSkillMapper.class), versions,
                session.getMapper(AiSkillAuditMapper.class), tenants,
                new SkillTrialRunner(llm, models, mock(AiUsageRecorder.class), json), impact, tx, json));
        db.update("INSERT INTO ai_agent_config (id,agent_code,agent_name,graph_key) VALUES (1,'helper','测试','conversational-assistant')");
        login(7L);
    }

    private <T> T managed(T target) {
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(tx.getTransactionManager());
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(advice);
        @SuppressWarnings("unchecked") T result = (T) proxy.getProxy();
        return result;
    }

    private void login(long userId) {
        TenantContextHolder.setTenantId(1L);
        var user = new UserContext();
        user.setUserId(userId);
        user.setAccountType(2);
        UserContext.set(user);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", "", "ai:skill:query"));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        UserContext.clear();
        TenantContextHolder.clear();
    }

    private SkillDtos.Draft draft(int revision, String content) {
        return new SkillDtos.Draft("process-check", "巡检方法", "流程积压", content, revision);
    }

    private String publish(long id) {
        var draft = service.detail(id);
        service.trial(id, draft.skill().revision());
        service.submit(id, draft.skill().revision() + 1);
        login(8L);
        service.review(id, new SkillDtos.Review(draft.skill().revision() + 2, draft.fingerprint(), true, "已核对样例"));
        login(7L);
        return service.publish(id, draft.skill().revision() + 3);
    }

    @Test
    void permissionToEditDoesNotAuthorizeOtherLifecycleActionsOrReadingWithoutQuery() {
        var factory = new ProxyFactory(new AiSkillController(service));
        factory.setProxyTargetClass(true);
        factory.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var api = (AiSkillController) factory.getProxy();
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("editor", "", "ai:skill:query", "ai:skill:edit"));
        long id = api.create(draft(0, "试稿")).getData();
        assertEquals(1, api.detail(id).getData().skill().revision());
        assertThrows(AccessDeniedException.class, () -> api.trial(id, new SkillDtos.Revision(1)));
        assertThrows(AccessDeniedException.class, () -> api.review(id, new SkillDtos.Review(1, "x", true, "通过")));
        assertThrows(AccessDeniedException.class, () -> api.publish(id, new SkillDtos.Revision(1)));
        assertThrows(AccessDeniedException.class, () -> api.withdraw(id, "test@1", new SkillDtos.Retirement("撤回", "x")));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("other", "", "ai:agent:config"));
        assertThrows(AccessDeniedException.class, () -> api.detail(id));
        assertTrue(prompts.isEmpty());
    }

    @Test
    void resavingTheSameTextKeepsAuthorAndSubmitterOutOfReview() {
        long id = service.create(draft(0, "巡检方法"));
        login(8L);
        service.edit(id, draft(1, "巡检方法"));
        service.trial(id, 2);
        service.submit(id, 3);
        var submitted = service.detail(id);
        assertEquals(7L, submitted.authorId());
        assertEquals(8L, submitted.submitterId());
        assertFalse(submitted.canReview());
        login(7L);
        assertFalse(service.detail(id).canReview());
        login(9L);
        assertTrue(service.detail(id).canReview());
    }

    @Test
    void aDraftChangedDuringModelCallsCannotReceiveThePreviousTrial() {
        long id = service.create(draft(0, "原稿"));
        onFirstCall = () -> service.edit(id, draft(1, "试跑期间改稿"));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.trial(id, 1)).getCode());
        var current = service.detail(id);
        assertEquals("试跑期间改稿", current.instructions());
        assertNull(current.trial());
        assertEquals(2, current.skill().revision());
        assertThrows(BusinessException.class, () -> service.submit(id, 2));
        assertTrue(current.history().stream().noneMatch(event -> "TRIAL".equals(event.action())));
    }

    @Test
    void preservesBindingsUntilExplicitChangeAndAllowsRollingBack() {
        Long id = service.create(draft(0, "第一版方法"));
        assertEquals(1, service.page("巡检", "DRAFT", 1, 20).total());
        assertEquals(1, service.page("", null, 1, 1000).total());
        assertThrows(BusinessException.class, () -> service.page("", null, 1, 1001));
        assertEquals(3, configs.getSkills(1L).catalog().size());
        var builtin = List.of("action-list@1");
        configs.updateSkills(1L, new AgentSkillUpdateRequest(List.of(), builtin));
        var one = publish(id);
        assertEquals("process-check@1", one);
        assertEquals(4, prompts.size());
        assertFalse(prompts.getFirst().contains("第一版方法"));
        assertTrue(prompts.getLast().contains("第一版方法"));
        var selected = List.of("action-list@1", one);
        assertEquals(builtin, configs.getSkills(1L).bindings());
        configs.updateSkills(1L, new AgentSkillUpdateRequest(builtin, selected));
        var run = new AiAgentRun();
        catalog.snapshot(configs.getById(1L), run, json);
        String old = run.getExecutionProfile();
        assertFalse(old.contains("第一版方法"));
        service.edit(id, draft(5, "第二版方法"));
        var two = publish(id);
        assertEquals("process-check@2", two);
        assertEquals(one, service.detail(id).trial().baselineRef());
        assertEquals(selected, configs.getSkills(1L).bindings());
        assertEquals(1, service.impact(id, one).agents().size());
        assertThrows(BusinessException.class, () -> catalog.resolve(List.of(one, two)));
        configs.updateSkills(1L, new AgentSkillUpdateRequest(selected, List.of(two)));
        assertTrue(catalog.prompt(old, json).contains("第一版方法"));
        configs.updateSkills(1L, new AgentSkillUpdateRequest(List.of(two), selected));
        assertEquals(selected, configs.getSkills(1L).bindings());
        SecurityContextHolder.clearContext();
        assertTrue(configs.getSkills(1L).catalog().stream().filter(s -> s.ref().equals(two))
                .allMatch(s -> s.instructions().isEmpty()));
        assertEquals(2, service.detail(id).versions().size());
    }

    @Test
    void refusesStaleEditsSelfReviewAndPublishingWithoutApproval() {
        Long id = service.create(draft(0, "原稿"));
        assertThrows(BusinessException.class, () -> service.create(draft(0, "重复编码")));
        assertThrows(BusinessException.class, () -> service.create(new SkillDtos.Draft("action-list", "冲突", "测试", "占用", 0)));
        assertThrows(BusinessException.class, () -> service.edit(id, draft(1, "<script>")));
        assertThrows(BusinessException.class, () -> service.edit(id, draft(1, "{{template}}")));
        assertThrows(BusinessException.class, () -> service.submit(id, 1));
        service.edit(id, draft(1, "新稿"));
        assertEquals(409, assertThrows(BusinessException.class, () -> service.edit(id, draft(1, "过期"))).getCode());
        invalid = true;
        service.trial(id, 2);
        assertThrows(BusinessException.class, () -> service.submit(id, 3));
        invalid = false;
        service.trial(id, 3);
        service.submit(id, 4);
        var review = service.detail(id);
        assertFalse(review.canReview());
        assertThrows(BusinessException.class, () -> service.edit(id, draft(5, "绕过审核")));
        assertThrows(BusinessException.class, () -> service.publish(id, 5));
        assertEquals(403, assertThrows(BusinessException.class, () -> service.review(id,
                new SkillDtos.Review(5, review.fingerprint(), true, "自审"))).getCode());
        login(8L);
        assertThrows(BusinessException.class, () -> service.review(id, new SkillDtos.Review(5, "错误指纹", true, "通过")));
        service.review(id, new SkillDtos.Review(5, review.fingerprint(), false, "请修改"));
        assertEquals("RETURNED", service.detail(id).skill().state());
        login(7L);
        service.edit(id, draft(6, "复核新稿"));
        assertNull(service.detail(id).trial());
        assertThrows(BusinessException.class, () -> service.submit(id, 7));
        UserContext.get().setAccountType(1);
        assertEquals(403, assertThrows(BusinessException.class, () -> service.detail(id)).getCode());
        assertThrows(BusinessException.class, () -> service.page(null, null, 1, 20));
    }

    @Test
    void retiringTheBaselineRequiresANewTrialBeforeSubmission() {
        long id = service.create(draft(0, "第一版方法"));
        String ref = publish(id);
        service.edit(id, draft(5, "修订后的方法"));
        assertEquals(ref, service.trial(id, 6).baselineRef());
        service.retire(id, ref, new SkillDtos.Retirement("停用对照版", service.impact(id, ref).hash()), false);
        assertThrows(BusinessException.class, () -> service.submit(id, 7));
        assertNull(service.trial(id, 7).baselineRef());
        service.submit(id, 8);
        assertEquals("REVIEW", service.detail(id).skill().state());
    }

    @Test
    void corruptedPublicationCannotRunButCanStillBeRemovedFromBindings() {
        long id = service.create(draft(0, "巡检方法"));
        String ref = publish(id);
        configs.updateSkills(1L, new AgentSkillUpdateRequest(List.of(), List.of(ref)));
        db.update("UPDATE ai_skill_version SET instructions='未审核内容' WHERE skill_ref=?", ref);
        assertThrows(BusinessException.class, () -> catalog.resolve(List.of(ref)));
        var directory = configs.getSkills(1L);
        assertEquals(List.of(ref), directory.bindings());
        assertTrue(directory.catalog().stream().noneMatch(item -> ref.equals(item.ref())));
        configs.updateSkills(1L, new AgentSkillUpdateRequest(directory.bindings(), List.of()));
        assertTrue(configs.getById(1L).getSkillBindings().isEmpty());
    }

    @Test
    void normalDisablePreservesRecoveryButWithdrawalCancelsOnlyMatchingWorkAcrossTenants() {
        Long id = service.create(draft(0, "巡检工作"));
        String ref = publish(id);
        configs.updateSkills(1L, new AgentSkillUpdateRequest(List.of(), List.of(ref)));
        var run = new AiAgentRun();
        catalog.snapshot(configs.getById(1L), run, json);
        var before = service.impact(id, ref);
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,status,execution_profile) VALUES "
                + "(20,7,71,'WAITING_APPROVAL',?),(21,8,81,'RUNNING',?),(22,8,81,'RUNNING',NULL)", run.getExecutionProfile(), run.getExecutionProfile());
        db.update("INSERT INTO ai_agent_todo(id,run_id,tenant_id,title) VALUES(30,20,7,'待审')");
        db.update("INSERT INTO ai_agent_approval_resume(todo_id,run_id,tenant_id,approved) VALUES(31,21,8,true)");
        db.update("INSERT INTO ai_agent_operation(run_id,tenant_id,agent_code,command_version,resource_type,resource_id,"
                + "source,requester_id,command_json,status) VALUES(20,7,'x',1,'order','42','test',71,'{}','WAITING')");
        assertThrows(BusinessException.class, () -> service.retire(id, ref, new SkillDtos.Retirement("过期", before.hash()), false));
        var impact = service.impact(id, ref);
        assertEquals(2, impact.runs().size());
        service.retire(id, ref, new SkillDtos.Retirement("例行停用", impact.hash()), false);
        assertThrows(BusinessException.class, () -> catalog.resolve(List.of(ref)));
        assertThrows(BusinessException.class, () -> catalog.snapshot(configs.getById(1L), new AiAgentRun(), json));
        assertTrue(catalog.prompt(run.getExecutionProfile(), json).contains("巡检工作"));
        service.retire(id, ref, new SkillDtos.Retirement("紧急下线", service.impact(id, ref).hash()), true);
        assertThrows(BusinessException.class, () -> catalog.prompt(run.getExecutionProfile(), json));
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM ai_agent_run WHERE status='CANCELLED'", Integer.class));
        assertEquals("RUNNING", db.queryForObject("SELECT status FROM ai_agent_run WHERE id=22", String.class));
        assertEquals("REJECTED", db.queryForObject("SELECT status FROM ai_agent_todo WHERE id=30", String.class));
        assertEquals("REJECTED", db.queryForObject("SELECT status FROM ai_agent_operation WHERE run_id=20", String.class));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM ai_agent_approval_resume", Integer.class));
        assertEquals(1L, TenantContextHolder.getTenantId());
        assertEquals("WITHDRAW", service.detail(id).history().getFirst().action());
        configs.updateSkills(1L, new AgentSkillUpdateRequest(List.of(ref), List.of()));
    }
}
