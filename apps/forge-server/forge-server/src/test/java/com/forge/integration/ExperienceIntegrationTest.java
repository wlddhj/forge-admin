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
import com.forge.modules.ai.agent.experience.ContributionService;
import com.forge.modules.ai.agent.experience.ExperienceService;
import com.forge.modules.ai.agent.experience.ExperienceTraceService;
import com.forge.modules.ai.agent.experience.MethodRefinement;
import com.forge.modules.ai.agent.experience.PersonalMethodService;
import com.forge.modules.ai.agent.experience.PlatformExperienceService;
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.api.model.AiTextRequest;
import com.forge.modules.ai.api.model.AiTextResult;
import com.forge.modules.ai.api.model.AiTextRuntime;
import com.forge.modules.ai.controller.admin.AiExperienceController;
import com.forge.modules.ai.controller.admin.AiExperiencePlusController;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Adopt;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Entry;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Reject;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Statistics;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Submit;
import com.forge.modules.ai.dto.skill.ExperiencePlus.AcceptCopy;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Decision;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Merge;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.entity.AiSkill;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiExperienceContributionMapper;
import com.forge.modules.ai.mapper.AiExperienceCopyMapper;
import com.forge.modules.ai.mapper.AiExperienceMapper;
import com.forge.modules.ai.mapper.AiPersonalMethodMapper;
import com.forge.modules.ai.mapper.AiSkillAuditMapper;
import com.forge.modules.ai.mapper.AiSkillMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillAuditMapper;
import com.forge.modules.ai.mapper.AiTenantSkillMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.impl.AiSkillServiceImpl;
import com.forge.modules.ai.service.impl.AiTenantSkillServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 同时走真实租户拦截器、方法权限、行锁和私有技能事务。试跑使用合成样本，无模型外呼。 */
class ExperienceIntegrationTest {
    private static final String SUBMIT = "ai:experience:submit";
    private static final String RUN = "ai:agent:query";
    private static final String REVIEW = "ai:experience:review";
    private static final String QUERY = "ai:tenant-skill:query";
    private static final String EDIT = "ai:tenant-skill:edit";
    private static final String PRIVATE = "原文不可分享";
    private final SkillTrialRunner trials = mock(SkillTrialRunner.class);
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private AiExperienceController api;
    private AiExperiencePlusController plus;
    private final AiTextRuntime text = mock(AiTextRuntime.class);
    private static final String CONTRIBUTE = "ai:experience:contribute";
    private static final String AUTHORIZE = "ai:experience:authorize";
    private static final String PLATFORM = "ai:experience:platform";
    private AiTenantSkillServiceImpl skills;

    @BeforeEach
    void setup() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("ai-experience-h2.sql"), new ClassPathResource("evaluation-h2.sql"),
                new ClassPathResource("ai-cost-h2.sql")).execute(data);
        db = new JdbcTemplate(data);
        tx = new TransactionTemplate(new DataSourceTransactionManager(data));
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_experience_copy", "ai_skill", "ai_skill_version", "ai_skill_audit"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(new MybatisPlusConfig(null).metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"),
                new ClassPathResource("mapper/ai/AiExperienceMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiAgentRunStepMapper.class, AiTenantSkillMapper.class,
                AiTenantSkillVersionMapper.class, AiTenantSkillAuditMapper.class, AiPersonalMethodMapper.class,
                AiExperienceContributionMapper.class, AiExperienceCopyMapper.class, AiSkillMapper.class,
                AiSkillAuditMapper.class, AiSkillVersionMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        skills = managed(new AiTenantSkillServiceImpl(session.getMapper(AiTenantSkillMapper.class),
                session.getMapper(AiTenantSkillVersionMapper.class), session.getMapper(AiTenantSkillAuditMapper.class),
                tenants, trials, mock(SkillImpactTracker.class), tx, new ObjectMapper(), runtime, new SkillCreatorAgent()));
        var service = managed(new ExperienceService(session.getMapper(AiExperienceMapper.class),
                session.getMapper(AiAgentRunMapper.class), session.getMapper(AiAgentRunStepMapper.class), tenants, skills));
        var controller = new ProxyFactory(new AiExperienceController(service));
        controller.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        api = (AiExperienceController) controller.getProxy();
        var global = managed(new AiSkillServiceImpl(session.getMapper(AiSkillMapper.class),
                session.getMapper(AiSkillVersionMapper.class), session.getMapper(AiSkillAuditMapper.class),
                tenants, trials, mock(SkillImpactTracker.class), tx, new ObjectMapper(), runtime, new SkillCreatorAgent()));
        var methods = managed(new PersonalMethodService(service, session.getMapper(AiPersonalMethodMapper.class),
                new MethodRefinement(text)));
        var traces = managed(new ExperienceTraceService(session.getMapper(AiExperienceMapper.class), service, skills, new ObjectMapper()));
        var copies = session.getMapper(AiExperienceCopyMapper.class);
        var contributions = managed(new ContributionService(service, traces, session.getMapper(AiExperienceMapper.class),
                session.getMapper(AiExperienceContributionMapper.class), copies));
        var enhanced = new ProxyFactory(new AiExperiencePlusController(methods, service, contributions, traces,
                managed(new PlatformExperienceService(copies, global))));
        enhanced.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        plus = (AiExperiencePlusController) enhanced.getProxy();
        login(7, 71, SUBMIT, RUN);
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,agent_id,status,input_summary,final_answer,execution_profile) "
                + "VALUES (91,7,71,1,'SUCCEEDED',?,?,?)", PRIVATE, PRIVATE + "\n1. 核实", PRIVATE);
        db.update("INSERT INTO ai_agent_run_step(run_id,tenant_id,seq,node_name,step_type,model_id,step_output) "
                + "VALUES (91,7,1,'decision','LLM',9,?)", PRIVATE);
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

    private void login(long tenant, long user, String... codes) {
        TenantContextHolder.setTenantId(tenant);
        var identity = new UserContext();
        identity.setTenantId(tenant);
        identity.setUserId(user);
        identity.setAccountType(1);
        UserContext.set(identity);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("test", null, codes));
    }

    @AfterEach
    void clear() {
        UserContext.clear();
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
    }

    private Entry submit() {
        return api.submit(91, new Submit(true, api.preview(91).getData().fingerprint())).getData();
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    @Test
    void traceProducesOnlyControlledMethodsAndRequiresMatchingAcceptance() {
        var first = api.preview(91).getData();
        assertNull(first.id());
        assertTrue(first.title().contains("步骤清单"));
        assertEquals(0, count("ai_experience"));
        assertThrows(BusinessException.class, () -> api.submit(91, new Submit(false, first.fingerprint())));
        db.update("UPDATE ai_agent_run SET team_id=12,agent_id=NULL,final_answer=?", PRIVATE + "\n| --- | --- |");
        db.update("INSERT INTO ai_agent_run_step(tenant_id,run_id,seq,node_name,step_type,tool_name,status,step_input) VALUES "
                + "(7,91,2,'tools','TOOL','workflow_backlog','SUCCESS',?),"
                + "(7,91,3,'tools','TOOL','document_search','SUCCESS',?),"
                + "(7,91,4,'tools','TOOL','document_search','SUCCESS',?),"
                + "(7,91,5,'tools','TOOL','sql_query','FAILED',?),"
                + "(7,91,6,'tools','TOOL',?,'SUCCESS',?),"
                + "(8,91,7,'tools','TOOL','my_todos','SUCCESS',?)", PRIVATE, PRIVATE, PRIVATE, PRIVATE, PRIVATE, PRIVATE, PRIVATE);
        assertThrows(BusinessException.class, () -> api.submit(91, new Submit(true, first.fingerprint())));
        var entry = submit();
        assertEquals("流程积压核对与对照表", entry.title());
        assertTrue(entry.description().contains("文档查证、分工复核"));
        assertTrue(entry.instructions().contains("未完成的核验"));
        assertEquals(1, entry.instructions().split("授权资料", -1).length - 1);
        assertFalse(entry.toString().contains(PRIVATE) || entry.description().contains("待办")
                || entry.description().contains("数据核对"));
        assertEquals(entry.id(), submit().id());
        assertEquals(1, count("ai_experience"));
        verifyNoInteractions(runtime, trials);
    }

    @Test
    void onlyOwnerOfSuccessfulConversationCanSubmitEvenWithAdministrativeAccess() {
        login(7, 72, SUBMIT, RUN);
        UserContext.get().setAccountType(2);
        assertThrows(BusinessException.class, () -> api.preview(91));
        login(8, 71, SUBMIT, RUN);
        assertThrows(BusinessException.class, () -> api.preview(91));
        login(7, 71, SUBMIT);
        assertThrows(AccessDeniedException.class, () -> api.preview(91));
        login(7, 71, SUBMIT, RUN);
        for (var type : List.of("BUSINESS", "MANUAL", "SCHEDULED", "API")) {
            db.update("UPDATE ai_agent_run SET trigger_type=?", type);
            assertThrows(BusinessException.class, () -> api.preview(91));
        }
        for (var state : List.of("RUNNING", "FAILED", "INVALID_OUTPUT", "WAITING_APPROVAL", "CANCELLED")) {
            db.update("UPDATE ai_agent_run SET trigger_type='CONVERSATION',status=?", state);
            assertThrows(BusinessException.class, () -> api.preview(91));
        }
        db.update("UPDATE ai_agent_run SET status='SUCCEEDED'");
        db.update("UPDATE ai_agent_run_step SET model_id=NULL");
        assertThrows(BusinessException.class, () -> api.preview(91));
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> api.preview(91));
        assertEquals(0, count("ai_experience"));
    }

    @Test
    void statisticsRequireBothPermissionsAndCountOnlyVisibleCandidatesAcrossPages() {
        assertThrows(AccessDeniedException.class, api::statistics);
        login(7, 71, REVIEW);
        assertThrows(AccessDeniedException.class, api::statistics);
        login(7, 71, QUERY);
        assertThrows(AccessDeniedException.class, api::statistics);
        login(7, 71, REVIEW, QUERY, SUBMIT, RUN);
        assertEquals(new Statistics(0, 0, 0, 0, 0, 0), api.statistics().getData());
        var mine = submit();
        // 同一租户混合自己的待审、他人的待审和终态。跨租户、逻辑删除的行不得进入任一计数。
        db.update("""
                INSERT INTO ai_experience(tenant_id,run_id,user_id,state,deleted,title,description,instructions,fingerprint)
                VALUES (7,92,72,'PENDING',0,'a','b','c','d'), (7,93,72,'ADOPTED',0,'a','b','c','d'),
                       (7,94,72,'REJECTED',0,'a','b','c','d'), (7,95,72,'WITHDRAWN',0,'a','b','c','d'),
                       (8,96,72,'PENDING',0,'a','b','c','d'), (7,97,72,'PENDING',1,'a','b','c','d')
                """);
        var stats = api.statistics().getData();
        assertEquals(new Statistics(5, 2, 1, 1, 1, 1), stats);
        assertEquals(api.page(null, 1, 1).getData().getTotal(), stats.total());
        assertEquals(api.page("PENDING", 2, 1).getData().getTotal(), stats.pending());
        login(7, 73, REVIEW, QUERY);
        assertEquals(2, api.statistics().getData().reviewable());
        api.reject(mine.id(), new Reject(mine.fingerprint(), "DUPLICATE"));
        assertEquals(new Statistics(5, 1, 1, 2, 1, 1), api.statistics().getData());
        TenantContextHolder.setTenantId(8L);
        assertThrows(BusinessException.class, api::statistics);
    }

    @Test
    void reviewerSeesOnlyLocalCandidatesAndCannotReviewOwnSubmission() {
        var row = submit();
        var input = new Adopt(row.fingerprint(), "new-skill");
        assertThrows(AccessDeniedException.class, () -> api.page(null, 1, 20));
        login(7, 71, QUERY, REVIEW, EDIT);
        assertTrue(api.page("PENDING", 1, 20).getData().getList().getFirst().mine());
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), input));
        assertThrows(BusinessException.class, () -> api.reject(row.id(), new Reject(row.fingerprint(), "DUPLICATE")));
        login(8, 72, QUERY, REVIEW, EDIT);
        assertEquals(0, api.page(null, 1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), input));
        login(7, 72, REVIEW, QUERY, SUBMIT, RUN);
        assertThrows(BusinessException.class, () -> api.withdraw(row.id()));
        assertThrows(BusinessException.class, () -> api.preview(91));
        assertThrows(AccessDeniedException.class, () -> api.adopt(row.id(), input));
        assertThrows(BusinessException.class, () -> api.reject(row.id(), new Reject("b".repeat(64), "DUPLICATE")));
        assertThrows(BusinessException.class, () -> api.reject(row.id(), new Reject(row.fingerprint(), PRIVATE)));
        api.reject(row.id(), new Reject(row.fingerprint(), "TOO_SPECIFIC"));
        login(7, 71, SUBMIT, RUN);
        var decided = submit();
        assertEquals("REJECTED", decided.state());
        assertEquals("TOO_SPECIFIC", decided.reason());
        assertThrows(BusinessException.class, () -> api.withdraw(row.id()));
        assertEquals(0, count("ai_tenant_skill"));
    }

    @Test
    void withdrawalIsFinalAndCannotBeReopenedByReplay() {
        var row = submit();
        api.withdraw(row.id());
        assertEquals("WITHDRAWN", submit().state());
        login(7, 72, REVIEW, QUERY, EDIT);
        assertEquals(new Statistics(1, 0, 0, 0, 1, 0), api.statistics().getData());
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), new Adopt(row.fingerprint(), "old")));
        assertEquals(0, count("ai_tenant_skill"));
    }

    @Test
    void staleOrDeletedSourceCannotCreateADraft() {
        var row = submit();
        var input = new Adopt(row.fingerprint(), "example");
        login(7, 72, REVIEW, QUERY, EDIT);
        db.update("UPDATE ai_experience SET instructions='替换'");
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), input));
        db.update("UPDATE ai_experience SET instructions=?", row.instructions());
        db.update("UPDATE ai_agent_run SET deleted=1");
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), input));
        assertEquals(0, count("ai_tenant_skill"));
        api.reject(row.id(), new Reject(row.fingerprint(), "INSUFFICIENT"));
    }

    @Test
    void adoptionCreatesOnlyPrivateDraftAndNormalPublicationGatesStillApply() {
        var row = submit();
        login(7, 72, REVIEW, QUERY, EDIT);
        long id = api.adopt(row.id(), new Adopt(row.fingerprint(), "practice")).getData();
        assertEquals(new Statistics(1, 0, 1, 0, 0, 0), api.statistics().getData());
        verifyNoInteractions(runtime, trials);
        var adopted = api.page("ADOPTED", 1, 20).getData().getList().getFirst();
        assertEquals(id, adopted.skillId());
        assertFalse(adopted.mine());
        var detail = skills.detail(id);
        assertEquals("DRAFT", detail.skill().state());
        assertEquals("采纳经验候选 #" + row.id(), detail.history().getFirst().comment());
        assertEquals(1, detail.skill().revision());
        assertEquals(adopted.draftHash(), detail.fingerprint());
        assertEquals(row.instructions(), detail.instructions());
        assertFalse(detail.toString().contains(PRIVATE));
        assertEquals(0, count("ai_skill"));
        assertEquals(0, count("ai_tenant_skill_binding"));
        assertEquals(0, count("ai_tenant_skill_version"));
        assertThrows(BusinessException.class, () -> skills.submit(id, 1));
        assertThrows(BusinessException.class, () -> skills.publish(id, 1));
        var sample = new SkillDtos.Sample("脱敏", "输入", "有效", true, 5, 3, 8);
        when(trials.compare(any(AiSkill.class), isNull(), anyLong())).thenReturn(
                new SkillDtos.Trial(detail.fingerprint(), "测试", null, List.of(sample), List.of(sample), List.of()));
        skills.trial(id, 1);
        skills.submit(id, 2);
        var review = new SkillDtos.Review(3, detail.fingerprint(), true, "试跑已核验");
        assertThrows(BusinessException.class, () -> skills.review(id, review));
        login(7, 73, QUERY, "ai:tenant-skill:review", "ai:tenant-skill:publish");
        skills.review(id, review);
        assertEquals("practice@1", skills.publish(id, 4));
        assertEquals(0, count("ai_tenant_skill_binding"));
        login(8, 72, QUERY, REVIEW, EDIT);
        assertThrows(BusinessException.class, () -> skills.detail(id));
    }

    @Test
    void rollbackAndDuplicateCodeLeavePendingAndNeverOverwriteAnExistingSkill() {
        var row = submit();
        login(7, 72, REVIEW, QUERY, EDIT);
        long original = skills.create(new SkillDtos.Draft("used", "原稿", "测试", "原方法", 0));
        assertThrows(BusinessException.class, () -> api.adopt(row.id(), new Adopt(row.fingerprint(), "used")));
        assertEquals("原方法", skills.detail(original).instructions());
        tx.executeWithoutResult(status -> {
            api.adopt(row.id(), new Adopt(row.fingerprint(), "other"));
            status.setRollbackOnly();
        });
        assertEquals(1, count("ai_tenant_skill"));
        assertEquals(1, count("ai_tenant_skill_audit"));
        assertEquals(1, api.page("PENDING", 1, 20).getData().getTotal());
        api.adopt(row.id(), new Adopt(row.fingerprint(), "other"));
        assertEquals(2, count("ai_tenant_skill"));
    }

    @Test
    void twoIndependentReviewersCannotCreateTwoDrafts() throws Exception {
        var row = submit();
        var ready = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = List.of(72, 73).stream().map(user -> pool.submit(() -> {
                login(7, user, REVIEW, QUERY, EDIT);
                try {
                    ready.countDown();
                    assertTrue(ready.await(5, TimeUnit.SECONDS));
                    api.adopt(row.id(), new Adopt(row.fingerprint(), "practice-" + user));
                    return 1;
                } catch (BusinessException conflict) {
                    assertEquals(409, conflict.getCode());
                    return 0;
                } finally {
                    clear();
                }
            })).toList();
            assertEquals(1, attempts.getFirst().get(10, TimeUnit.SECONDS) + attempts.getLast().get(10, TimeUnit.SECONDS));
        }
        assertEquals("ADOPTED", api.preview(91).getData().state());
        assertEquals(1, count("ai_tenant_skill"));
        assertEquals(1, count("ai_tenant_skill_audit"));
    }

    @Test
    void personalSaveUseDeleteAndShareRemainSeparateAndOwnerScoped() {
        var input = new Submit(true, api.preview(91).getData().fingerprint());
        var method = plus.save(91, input).getData();
        assertEquals(method.id(), plus.save(91, input).getData().id());
        assertEquals(1, plus.personal(1, 20).getData().getTotal());
        assertEquals(0, count("ai_experience"));
        assertEquals(0, count("ai_experience_contribution"));
        login(7, 72, SUBMIT, RUN);
        assertThrows(BusinessException.class, () -> plus.delete(method.id()));
        assertThrows(BusinessException.class, () -> plus.get(method.id()));
        login(8, 71, SUBMIT, RUN);
        assertEquals(0, plus.personal(1, 20).getData().getTotal());
        login(7, 71, SUBMIT, RUN);
        assertEquals(method.instructions(), plus.get(method.id()).getData().instructions());
        api.submit(91, input);
        plus.delete(method.id());
        assertEquals(1, plus.mine(1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> plus.get(method.id()));
        assertFalse(method.id().equals(plus.save(91, input).getData().id()));
        verifyNoInteractions(text);
    }

    @Test
    void assistanceSeesOnlyWhitelistedSummaryAndCannotReturnFreeText() {
        assertThrows(AccessDeniedException.class, () -> plus.assist(91));
        login(7, 71, SUBMIT, RUN, "ai:agent:run", "ai:experience:assist");
        when(text.generate(any())).thenReturn(
                new AiTextResult(AiTextResult.Status.SUCCESS, "{\"check\":\"EVIDENCE\"}", 1L, "m", "p", 1, 1, null),
                new AiTextResult(AiTextResult.Status.SUCCESS, "{\"check\":\"私有客户参数\"}", 1L, "m", "p", 1, 1, null));
        var suggestion = plus.assist(91).getData();
        var input = ArgumentCaptor.forClass(AiTextRequest.class);
        verify(text).generate(input.capture());
        assertFalse(input.getValue().input().contains(PRIVATE));
        assertTrue(input.getValue().input().contains("按依赖顺序"));
        assertTrue(suggestion.instructions().contains("待证假设"));
        assertEquals(0, count("ai_personal_method"));
        assertEquals(0, count("ai_experience"));
        assertThrows(BusinessException.class, () -> plus.assist(91));
        var method = plus.save(91, new Submit(true, suggestion.fingerprint())).getData();
        assertEquals(suggestion.instructions(), api.submit(91, new Submit(true, method.fingerprint())).getData().instructions());
    }

    @Test
    void mergingRequiresBothFreshPreviewsAndAnIndependentReviewer() {
        var row = submit();
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,agent_id,status,final_answer) VALUES(92,7,72,1,'SUCCEEDED','1. 示例')");
        db.update("INSERT INTO ai_agent_run_step(run_id,tenant_id,seq,node_name,step_type,model_id) VALUES(92,7,1,'decision','LLM',9)");
        login(7, 72, SUBMIT, RUN, QUERY, REVIEW, EDIT);
        var peer = api.submit(92, new Submit(true, api.preview(92).getData().fingerprint())).getData();
        var input = new Merge(row.fingerprint(), peer.id(), peer.fingerprint(), "combined");
        assertTrue(plus.similar(row.id()).getData().isEmpty());
        assertThrows(BusinessException.class, () -> plus.merge(row.id(), input));
        login(8, 73, QUERY, REVIEW, EDIT);
        assertTrue(plus.similar(row.id()).getData().isEmpty());
        login(7, 73, QUERY, REVIEW, EDIT);
        assertEquals(peer.id(), plus.similar(row.id()).getData().getFirst().id());
        assertThrows(BusinessException.class, () -> plus.merge(row.id(),
                new Merge(row.fingerprint(), peer.id(), row.fingerprint(), "combined")));
        long draft = plus.merge(row.id(), input).getData();
        assertEquals(1, count("ai_tenant_skill"));
        assertEquals(2, api.statistics().getData().adopted());
        assertEquals(draft, plus.trace(peer.id()).getData().skillId());
        assertThrows(BusinessException.class, () -> plus.merge(row.id(), input));
    }

    private Entry adopted() {
        var row = submit();
        login(7, 72, REVIEW, QUERY, EDIT);
        api.adopt(row.id(), new Adopt(row.fingerprint(), "practice"));
        login(7, 71, SUBMIT, RUN, CONTRIBUTE);
        var existing = plus.mine(1, 20).getData().getList().getFirst();
        assertNull(existing.requestId());
        assertEquals(0, count("ai_experience_copy"));
        return existing.candidate();
    }

    private void reviewer() {
        login(7, 72, REVIEW, QUERY, AUTHORIZE, "ai:evaluation:query", "ai:evaluation:report", "ai:cost:tenant");
    }

    private void platform(long id) {
        login(8, id, PLATFORM, "ai:skill:query", "ai:skill:edit");
        UserContext.get().setAccountType(2);
    }

    @Test
    void optInIsSeparateAndWithdrawalOrTenantDenialCanNeverBeReplayed() {
        var row = adopted();
        var consent = new Submit(true, row.fingerprint());
        assertThrows(BusinessException.class, () -> plus.request(row.id(), new Submit(false, row.fingerprint())));
        assertEquals(0, count("ai_experience_contribution"));
        long request = plus.request(row.id(), consent).getData();
        assertEquals(request, plus.request(row.id(), consent).getData());
        tx.executeWithoutResult(status -> {
            plus.withdraw(request);
            assertThrows(BusinessException.class, () -> plus.request(row.id(), consent));
            reviewer();
            assertThrows(BusinessException.class, () -> plus.decide(request, new Decision(row.fingerprint(), true, 10L)));
            status.setRollbackOnly();
        });
        login(7, 71, QUERY, REVIEW, AUTHORIZE);
        var deny = new Decision(row.fingerprint(), false, null);
        assertThrows(BusinessException.class, () -> plus.decide(request, deny));
        login(8, 72, QUERY, REVIEW, AUTHORIZE);
        assertEquals(0, plus.queue(1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> plus.decide(request, deny));
        reviewer();
        assertEquals(1, plus.queue(1, 20).getData().getTotal());
        assertThrows(BusinessException.class, () -> plus.decide(request, new Decision(row.fingerprint(), true, 10L)));
        plus.decide(request, deny);
        login(7, 71, SUBMIT, RUN, CONTRIBUTE);
        assertEquals("DENIED", plus.mine(1, 20).getData().getList().getFirst().state());
        assertThrows(BusinessException.class, () -> plus.request(row.id(), consent));
        assertEquals(0, count("ai_experience_copy"));
    }

    /** 在隔离库构造一个已发布版本、两侧结果和跨租户同名引用，不启动模型。 */
    private void evidence() {
        db.update("""
                INSERT INTO ai_tenant_skill_version (tenant_id,skill_code,skill_name,description,instructions,skill_ref,
                    content_hash,version_no,state,author_id,reviewer_id)
                SELECT tenant_id,skill_code,skill_name,description,instructions,'practice@1',content_hash,1,'ACTIVE',72,73
                FROM ai_tenant_skill
                """);
        db.update("""
                INSERT INTO ai_agent_task(id,tenant_id,user_id,task_type,scope_key,subject_key,title,status,total_count,input_json)
                VALUES (9,7,72,'eval','a','a','样例','SUCCEEDED',2,'{}')
                """);
        db.update("""
                INSERT INTO ai_evaluation_batch (id,tenant_id,set_id,agent_id,task_id,factor,plan_json,pilot_state,create_by)
                VALUES(10,7,1,1,9,'SKILL','{"base":{"skills":[]},"candidate":{"skills":["tenant:practice@1"]}}','NONE',72)
                """);
        db.update("""
                INSERT INTO ai_evaluation_item (tenant_id,batch_id,sample_no,side,outcome,output_text,reason,duration_ms,estimated_cost,create_by)
                VALUES (7,10,1,'BASE','FAIL','保密样本','',113,NULL,72),(7,10,1,'CANDIDATE','PASS','保密回答','',82,0.023,72)
                """);
        for (var ref : List.of("|tenant:practice@1|", "|tenant:practice@1|", "|tenant:practice@10|", "|platform:practice@1|")) {
            db.update("""
                    INSERT INTO ai_cost_call(tenant_id,call_key,month_start,user_id,source,model_id,model_name,run_id,
                                 skill_refs,price_version,usage_type,state,reserved,amount,sent_time)
                    VALUES(7,?,CURRENT_DATE,71,'AGENT',1,'model',91,?,'price','ACTUAL','SETTLED',0,0.024,NOW()),
                          (8,?,CURRENT_DATE,71,'AGENT',1,'model',92,?,'price','ACTUAL','SETTLED',0,0.024,NOW())
                    """, UUID.randomUUID().toString(), ref, UUID.randomUUID().toString(), ref);
        }
    }

    @Test
    void traceChecksPermissionsAndMatchesOnlyExactTenantReferencesAndPairedResults() {
        var row = adopted();
        evidence();
        login(7, 72, QUERY, REVIEW);
        var hidden = plus.trace(row.id()).getData().versions().getFirst();
        assertNull(hidden.usage());
        assertNull(hidden.comparison());
        reviewer();
        var version = plus.trace(row.id()).getData().versions().getFirst();
        assertTrue(version.original());
        assertEquals(1, version.usage().runs());
        assertEquals(2, version.usage().calls());
        assertEquals(0.048, version.usage().spent().doubleValue(), 0.00001);
        assertNull(version.comparison().base().cost());
        assertEquals(82, version.comparison().candidate().averageMs());
        assertEquals(1, version.comparison().candidate().passed());
        db.update("UPDATE ai_evaluation_batch SET plan_json=REPLACE(plan_json,'practice@1','practice@10')");
        assertNull(plus.trace(row.id()).getData().versions().getFirst().comparison());
    }

    @Test
    void onlyApprovedSnapshotReachesPlatformAndRequiresIndependentReviewAndPublication() {
        var row = adopted();
        var request = plus.request(row.id(), new Submit(true, row.fingerprint())).getData();
        evidence();
        reviewer();
        var approve = new Decision(row.fingerprint(), true, 10L);
        assertThrows(BusinessException.class, () -> plus.decide(request, new Decision(row.fingerprint(), true, 9L)));
        tx.executeWithoutResult(status -> {
            plus.decide(request, approve);
            status.setRollbackOnly();
        });
        assertEquals(0, count("ai_experience_copy"));
        plus.decide(request, approve);
        assertThrows(BusinessException.class, () -> plus.decide(request, approve));
        assertEquals(1, count("ai_experience_copy"));
        assertEquals(0, db.queryForObject("SELECT create_by FROM ai_experience_copy", Long.class));
        login(8, 73, PLATFORM, "ai:skill:query", "ai:skill:edit");
        assertThrows(BusinessException.class, () -> plus.copies(null, 1, 20));
        platform(71);
        var copy = plus.copies(null, 1, 20).getData().getList().getFirst();
        assertFalse(copy.reviewable());
        assertFalse(copy.fingerprint().equals(row.fingerprint()));
        assertFalse(copy.toString().contains(PRIVATE) || copy.toString().contains("保密") || copy.toString().contains("practice"));
        var input = new AcceptCopy(copy.fingerprint(), "shared-method", true);
        assertThrows(BusinessException.class, () -> plus.adopt(copy.id(), input));
        platform(72);
        assertThrows(BusinessException.class, () -> plus.reject(copy.id(), new Submit(true, copy.fingerprint())));
        platform(73);
        assertThrows(BusinessException.class, () -> plus.adopt(copy.id(), new AcceptCopy(copy.fingerprint(), "shared-method", false)));
        plus.adopt(copy.id(), input);
        assertThrows(BusinessException.class, () -> plus.adopt(copy.id(), input));
        assertEquals("DRAFT", plus.platformTrace(copy.id()).getData().state());
        assertEquals(1, count("ai_skill"));
        assertEquals(0, count("ai_skill_version"));
        assertEquals(0, count("ai_skill_grant"));
        login(7, 71, SUBMIT, RUN);
        assertEquals("ADOPTED", plus.mine(1, 20).getData().getList().getFirst().state());
    }

    @Test
    void concurrentWithdrawalAndApprovalHaveExactlyOneWinner() throws Exception {
        var row = adopted();
        long id = plus.request(row.id(), new Submit(true, row.fingerprint())).getData();
        evidence();
        var barrier = new CountDownLatch(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = List.of(true, false).stream().map(owner -> pool.submit(() -> {
                if (owner) login(7, 71, SUBMIT, RUN);
                else reviewer();
                try {
                    barrier.countDown();
                    assertTrue(barrier.await(5, TimeUnit.SECONDS));
                    if (owner) plus.withdraw(id);
                    else plus.decide(id, new Decision(row.fingerprint(), true, 10L));
                    return 1;
                } catch (BusinessException conflict) {
                    assertEquals(409, conflict.getCode());
                    return 0;
                } finally {
                    clear();
                }
            })).toList();
            int withdrawn = results.getFirst().get(10, TimeUnit.SECONDS);
            int approved = results.getLast().get(10, TimeUnit.SECONDS);
            assertEquals(1, withdrawn + approved);
            assertEquals(approved, count("ai_experience_copy"));
            assertEquals(withdrawn == 1 ? "WITHDRAWN" : "PENDING", plus.mine(1, 10).getData().getList().getFirst().state());
        }
    }

    @Test
    void deletedSourceOrRetiredVersionFailsClosedAndPlatformRejectionIsTerminal() {
        db.update("""
                INSERT INTO ai_agent_run_step(tenant_id,run_id,seq,node_name,step_type,tool_name,status,step_input)
                VALUES(7,91,2,'tools','TOOL','tenant_private_tool','SUCCESS','客户甲的私有参数')
                """);
        var row = adopted();
        long id = plus.request(row.id(), new Submit(true, row.fingerprint())).getData();
        evidence();
        reviewer();
        var decision = new Decision(row.fingerprint(), true, 10L);
        db.update("UPDATE ai_agent_run SET deleted=1");
        assertThrows(BusinessException.class, () -> plus.decide(id, decision));
        db.update("UPDATE ai_agent_run SET deleted=0");
        db.update("UPDATE ai_tenant_skill_version SET state='DISABLED'");
        assertThrows(BusinessException.class, () -> plus.decide(id, decision));
        assertEquals(0, count("ai_experience_copy"));
        db.update("UPDATE ai_tenant_skill_version SET state='ACTIVE'");
        plus.decide(id, decision);
        platform(73);
        var copy = plus.copies(null, 1, 20).getData().getList().getFirst();
        assertFalse(copy.toString().contains("客户甲") || copy.toString().contains("tenant_private_tool"));
        plus.reject(copy.id(), new Submit(true, copy.fingerprint()));
        assertThrows(BusinessException.class, () -> plus.adopt(copy.id(), new AcceptCopy(copy.fingerprint(), "shared", true)));
        assertEquals(0, count("ai_skill"));
    }
}
