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
import com.forge.modules.ai.agent.skill.SkillCreatorAgent;
import com.forge.modules.ai.agent.skill.TenantSkillCatalog;
import com.forge.modules.ai.agent.skill.SkillImpactTracker;
import com.forge.modules.ai.agent.skill.SkillTrialRunner;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.controller.admin.AiSkillAccessController;
import com.forge.modules.ai.controller.admin.AiSkillController;
import com.forge.modules.ai.controller.admin.AiTenantSkillController;
import com.forge.modules.ai.dto.request.AgentSkillUpdateRequest;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.dto.skill.SkillDtos;
import com.forge.modules.ai.dto.team.TeamMemberItem;
import com.forge.modules.ai.dto.team.TeamSaveRequest;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import com.forge.modules.ai.entity.AiAgentRun;
import com.forge.modules.ai.entity.AiAgentTeamMember;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentApprovalResumeMapper;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMemberMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiSkillGrantMapper;
import com.forge.modules.ai.mapper.AiSkillAuditMapper;
import com.forge.modules.ai.mapper.AiSkillMapper;
import com.forge.modules.ai.mapper.AiSkillVersionMapper;
import com.forge.modules.ai.mapper.AiTenantSkillAuditMapper;
import com.forge.modules.ai.mapper.AiTenantSkillBindingMapper;
import com.forge.modules.ai.mapper.AiTenantSkillMapper;
import com.forge.modules.ai.mapper.AiTenantSkillVersionMapper;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.ai.service.AiSkillGrantService;
import com.forge.modules.ai.service.AiTenantSkillBindingService;
import com.forge.modules.ai.service.AiUsageRecorder;
import com.forge.modules.ai.service.impl.AiAgentConfigServiceImpl;
import com.forge.modules.ai.service.impl.AiAgentTeamServiceImpl;
import com.forge.modules.ai.service.impl.AiSkillServiceImpl;
import com.forge.modules.ai.service.impl.AiTenantSkillServiceImpl;
import com.forge.modules.system.api.tenant.TenantApi;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 使用真实租户拦截器、独立 H2 和事务代理，模型仅返回虚构样例。 */
class SkillCenterIntegrationTest {
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> prompts = new ArrayList<>();
    private final AgentRuntime runtime = mock(AgentRuntime.class);
    private final SkillCreatorAgent creator = new SkillCreatorAgent();
    private boolean invalid;
    private Runnable onFirstCall = () -> {};
    private TransactionTemplate tx;
    private JdbcTemplate db;
    private AiSkillServiceImpl service;
    private AiAgentConfigServiceImpl configs;
    private AiAgentTeamServiceImpl teams;
    private AgentSkillCatalog catalog;
    private AiTenantSkillServiceImpl privateSkills;
    private AiSkillGrantService grants;
    private AiTenantSkillBindingService bindings;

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
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiAgentRunMapper.xml"),
                new ClassPathResource("mapper/ai/AiTenantSkillBindingMapper.xml"),
                new ClassPathResource("mapper/ai/AiSkillGrantMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> type : List.of(AiSkillMapper.class, AiSkillVersionMapper.class, AiSkillAuditMapper.class,
                AiTenantSkillMapper.class, AiTenantSkillVersionMapper.class, AiTenantSkillAuditMapper.class,
                AiAgentTeamMapper.class, AiAgentTeamMemberMapper.class,
                AiAgentConfigMapper.class, AiAgentTodoMapper.class, AiAgentOperationMapper.class, AiAgentApprovalResumeMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var versions = session.getMapper(AiSkillVersionMapper.class);
        var agents = session.getMapper(AiAgentConfigMapper.class);
        var grantRows = session.getMapper(AiSkillGrantMapper.class);
        var bindingRows = session.getMapper(AiTenantSkillBindingMapper.class);
        var localVersions = session.getMapper(AiTenantSkillVersionMapper.class);
        var tenantCatalog = new TenantSkillCatalog(versions, localVersions, grantRows, bindingRows, tenants, json);
        catalog = new AgentSkillCatalog(versions, tenantCatalog);
        grants = managed(new AiSkillGrantService(session.getMapper(AiSkillMapper.class), versions, grantRows, mock(TenantApi.class)));
        bindings = managed(new AiTenantSkillBindingService(agents, session.getMapper(AiAgentTeamMapper.class),
                session.getMapper(AiAgentTeamMemberMapper.class), bindingRows, tenantCatalog, tenants, json));
        teams = managed(new AiAgentTeamServiceImpl(session.getMapper(AiAgentTeamMapper.class),
                session.getMapper(AiAgentTeamMemberMapper.class), agents, mock(ToolRegistry.class), bindingRows, tenants));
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
                session.getMapper(AiAgentApprovalResumeMapper.class), session.getMapper(AiTenantSkillBindingMapper.class), json));
        privateSkills = managed(new AiTenantSkillServiceImpl(session.getMapper(AiTenantSkillMapper.class),
                localVersions, session.getMapper(AiTenantSkillAuditMapper.class), tenants,
                new SkillTrialRunner(llm, models, mock(AiUsageRecorder.class), json), impact, tx, json, runtime, creator));
        service = managed(new AiSkillServiceImpl(session.getMapper(AiSkillMapper.class), versions,
                session.getMapper(AiSkillAuditMapper.class), tenants,
                new SkillTrialRunner(llm, models, mock(AiUsageRecorder.class), json), impact, tx, json, runtime, creator));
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

    private void tenant(long tenant, long user) {
        login(user);
        TenantContextHolder.setTenantId(tenant);
        UserContext.get().setTenantId(tenant);
        UserContext.get().setAccountType(1);
    }

    private Long releasePrivate(long tenant, String instructions) {
        tenant(tenant, 71);
        long id = privateSkills.create(draft(0, instructions));
        var result = privateSkills.trial(id, 1);
        assertNull(result.baselineRef());
        privateSkills.submit(id, 2);
        tenant(tenant, 72);
        privateSkills.review(id, new SkillDtos.Review(3, result.fingerprint(), true, "核验通过"));
        assertEquals("process-check@1", privateSkills.publish(id, 4));
        return id;
    }

    private SkillDtos.Selection select(boolean inherit, String ref) {
        return new SkillDtos.Selection(inherit, List.of(), false, List.of(ref));
    }

    @Test
    void privateDraftsVersionsAndRunsAreIsolatedEvenWhenCodesMatch() {
        long first = releasePrivate(10, "甲租户专用");
        var ref = "tenant:process-check@1";
        assertThrows(BusinessException.class, () -> service.detail(first));
        bindings.update(0, 1, select(true, ref));
        var run = new AiAgentRun();
        catalog.snapshotOverride(catalog.override(configs.getById(1L)).orElseThrow(), run, json);
        assertTrue(catalog.prompt(run.getExecutionProfile(), json).contains("甲租户专用"));
        assertFalse(run.getExecutionProfile().contains("甲租户专用"));
        assertThrows(BusinessException.class, () -> bindings.update(0, 1, select(true, ref)));
        tenant(20, 71);
        assertEquals(0L, privateSkills.page("", null, 1, 20).total());
        assertThrows(BusinessException.class, () -> privateSkills.detail(first));
        assertThrows(BusinessException.class, () -> privateSkills.edit(first, draft(5, "禁止覆盖")));
        assertThrows(BusinessException.class, () -> bindings.update(0, 1, select(true, ref)));
        long second = releasePrivate(20, "乙租户专用");
        assertEquals(1L, privateSkills.page("", null, 1, 20).total());
        assertEquals(5, privateSkills.detail(second).history().size());
        assertEquals(1, privateSkills.detail(second).versions().size());
        assertTrue(bindings.get(0, 1).inherited());
        assertTrue(bindings.get(0, 1).catalog().stream().noneMatch(v -> v.instructions().contains("甲租户")));
        assertThrows(BusinessException.class, () -> catalog.prompt(run.getExecutionProfile(), json));
        bindings.update(0, 1, select(true, ref));
        var other = new AiAgentRun();
        catalog.snapshotOverride(List.of(ref), other, json);
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,status,execution_profile) VALUES "
                + "(1,10,71,'RUNNING',?),(2,20,71,'RUNNING',?)", run.getExecutionProfile(), other.getExecutionProfile());
        var impact = privateSkills.impact(second, "process-check@1");
        assertEquals(1, impact.runs().size());
        assertEquals(1, impact.tenantBindingCount());
        privateSkills.retire(second, "process-check@1", new SkillDtos.Retirement("退回", impact.hash()), true);
        assertEquals("CANCELLED", db.queryForObject("SELECT status FROM ai_agent_run WHERE id=2", String.class));
        tenant(10, 71);
        assertEquals("RUNNING", db.queryForObject("SELECT status FROM ai_agent_run WHERE id=1", String.class));
        assertTrue(catalog.prompt(run.getExecutionProfile(), json).contains("甲租户专用"));
        TenantContextHolder.setTenantId(20L);
        assertThrows(BusinessException.class, () -> bindings.get(0, 1));
        TenantContextHolder.setTenantId(10L);
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> privateSkills.detail(first));
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> bindings.get(0, 1));
    }

    @Test
    void grantsArePerTenantAndVersionAndNeverBecomeGlobalBindings() {
        long id = service.create(draft(0, "全局方法"));
        var ref = publish(id);
        grants.change(id, ref, new SkillDtos.Distribution(10L, true));
        assertEquals(1L, TenantContextHolder.getTenantId());
        assertEquals(10L, grants.list(id, ref).getFirst().tenantId());
        service.edit(id, draft(5, "另一个版本"));
        publish(id);
        tenant(20, 73);
        assertEquals(3, bindings.get(0, 1).catalog().size());
        assertThrows(BusinessException.class, () -> grants.change(id, ref, new SkillDtos.Distribution(20L, true)));
        assertThrows(BusinessException.class, () -> bindings.update(0, 1, select(true, "platform:" + ref)));
        tenant(10, 71);
        assertEquals(4, bindings.get(0, 1).catalog().size());
        assertThrows(BusinessException.class, () -> bindings.update(0, 1, select(true, ref)));
        assertThrows(BusinessException.class, () -> bindings.update(0, 1, select(true, "platform:process-check@2")));
        bindings.update(0, 1, select(true, "platform:" + ref));
        assertNull(configs.getById(1L).getSkillBindings());
        var run = new AiAgentRun();
        catalog.snapshotOverride(List.of("platform:" + ref), run, json);
        assertTrue(catalog.prompt(run.getExecutionProfile(), json).contains("全局方法"));
        login(7);
        assertEquals(1, service.impact(id, ref).tenantBindingCount());
        grants.change(id, ref, new SkillDtos.Distribution(10L, false));
        tenant(10, 71);
        assertThrows(BusinessException.class, () -> catalog.prompt(run.getExecutionProfile(), json));
        var previous = bindings.get(0, 1);
        assertEquals(3, previous.catalog().size());
        bindings.update(0, 1, new SkillDtos.Selection(false, previous.bindings(), false, List.of()));
        assertFalse(bindings.get(0, 1).inherited());
        bindings.update(0, 1, new SkillDtos.Selection(false, List.of(), true, List.of()));
        assertTrue(bindings.get(0, 1).inherited());
    }

    @Test
    void bindingPermissionsAndTargetOwnershipAreCheckedTogether() {
        db.update("INSERT INTO ai_agent_team (id,tenant_id) VALUES (5,10),(6,20)");
        db.update("INSERT INTO ai_agent_team_member (team_id,tenant_id,agent_id) VALUES (5,10,1)");
        var factory = new ProxyFactory(new AiSkillAccessController(grants, bindings));
        factory.setProxyTargetClass(true);
        factory.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var api = (AiSkillAccessController) factory.getProxy();
        tenant(10, 71);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("editor", "",
                "ai:tenant-skill:query", "ai:tenant-skill:bind", "ai:agent:query"));
        assertTrue(api.get(0, 1).getData().inherited());
        assertThrows(AccessDeniedException.class, () -> api.get(5, 1));
        assertThrows(AccessDeniedException.class, () -> api.list(1, "process-check@1"));
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("editor", "",
                "ai:tenant-skill:query", "ai:tenant-skill:bind", "ai:team:edit"));
        assertThrows(BusinessException.class, () -> api.get(6, 0));
        assertThrows(BusinessException.class, () -> api.get(5, 2));
        api.update(5, 0, select(false, "builtin:action-list@1"));
        api.update(5, 1, select(false, "builtin:evidence-check@1"));
        assertEquals(List.of("builtin:evidence-check@1"), api.get(5, 1).getData().bindings());
        assertEquals(List.of("builtin:action-list@1"), api.get(5, 0).getData().bindings());
        assertThrows(BusinessException.class, () -> api.update(5, 1,
                new SkillDtos.Selection(false, List.of("builtin:evidence-check@1"), true, List.of())));
    }

    private TeamMemberItem member(long id) {
        var item = new TeamMemberItem();
        item.setAgentId(id);
        item.setMemberRole("专家" + id);
        return item;
    }

    /** 结构化计划随成员原子更新，换序不转移授权，旧客户端不能悄悄清空规则。 */
    @Test
    void structuredPlanIsBoundToMemberIdsAndRejectsStaleEdits() {
        tenant(10, 71);
        db.update("INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key) VALUES(2,'second','专家二','conversational-assistant')");
        db.update("INSERT INTO ai_agent_team(id,tenant_id,team_code,team_name,status) VALUES(5,10,'ops','巡检',1)");
        var request = new TeamSaveRequest();
        request.setTeamCode("ops");
        request.setTeamName("巡检");
        request.setSupervisorPrompt("分配任务");
        request.setMaxRounds(3);
        request.setMembers(List.of(member(2), member(1)));
        var rules = List.of(new TeamTaskRule(1L, "积压统计", List.of()), new TeamTaskRule(2L, "分级建议", List.of(1L)));
        request.setTaskPlan(rules);
        teams.update(5L, request);
        request.setMembers(List.of(member(1), member(2)));
        teams.update(5L, request);
        assertEquals(rules, teams.get(5L).getTaskPlan());
        request.setTaskPlan(null);
        assertThrows(BusinessException.class, () -> teams.update(5L, request));
        request.setTaskPlan(List.of(new TeamTaskRule(1L, "积压统计", List.of(2L)), rules.get(1)));
        assertThrows(BusinessException.class, () -> teams.update(5L, request));
        assertEquals(rules, teams.get(5L).getTaskPlan());
        request.setTaskPlan(List.of());
        teams.update(5L, request);
        assertTrue(teams.get(5L).getTaskPlan().isEmpty());
    }

    @Test
    void replacingMembersKeepsOnlyContinuousRolesAndDeletionClearsTheWholeTeam() {
        tenant(10, 71);
        db.update("INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key) VALUES(2,'second','专家二','conversational-assistant')");
        db.update("INSERT INTO ai_agent_team(id,tenant_id,team_code,team_name,status) VALUES(5,10,'ops','巡检',1)");
        db.update("INSERT INTO ai_agent_team_member(team_id,tenant_id,agent_id) VALUES(5,10,1),(5,10,2)");
        String ref = "builtin:action-list@1";
        for (long id : List.of(0L, 1L, 2L)) bindings.update(5, id, select(false, ref));
        bindings.update(0, 1, select(true, ref));
        var request = new TeamSaveRequest();
        request.setTeamCode("ops");
        request.setTeamName("巡检");
        request.setSupervisorPrompt("分配任务");
        request.setMaxRounds(2);
        request.setMembers(List.of(member(2)));
        teams.update(5L, request);
        assertThrows(BusinessException.class, () -> bindings.get(5, 1));
        request.setMembers(List.of(member(2), member(1)));
        teams.update(5L, request);
        assertEquals(List.of(ref), bindings.get(5, 0).bindings());
        assertEquals(List.of(ref), bindings.get(5, 2).bindings());
        assertTrue(bindings.get(5, 1).bindings().isEmpty());
        teams.delete(List.of(5L));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM ai_tenant_skill_binding WHERE team_id=5 AND bindings IS NOT NULL",
                Integer.class));
        assertEquals(List.of(ref), bindings.get(0, 1).bindings());
    }

    @Test
    void platformWithdrawalIncludesExpertSnapshotsAndRejectsChangedMembership() {
        long id = service.create(draft(0, "平台专家方法"));
        String ref = publish(id);
        grants.change(id, ref, new SkillDtos.Distribution(10L, true));
        tenant(10, 71);
        db.update("INSERT INTO ai_agent_team(id,tenant_id) VALUES (5,10)");
        db.update("INSERT INTO ai_agent_team_member(team_id,tenant_id,agent_id) VALUES (5,10,1)");
        bindings.update(5, 1, select(false, "platform:" + ref));
        var expert = new AiAgentTeamMember();
        expert.setAgentId(1L);
        var run = new AiAgentRun();
        run.setTeamId(5L);
        catalog.snapshotTeam(List.of(expert), run, json);
        assertThrows(BusinessException.class, () -> catalog.teamPrompts(run, List.of(), json));
        var promptsByRole = catalog.teamPrompts(run, List.of(expert), json);
        assertTrue(promptsByRole.get(1L).contains("平台专家方法"));
        assertTrue(promptsByRole.get(0L).isEmpty());
        db.update("INSERT INTO ai_agent_run(id,team_id,tenant_id,user_id,status,execution_profile) VALUES "
                + "(11,5,10,71,'WAITING_APPROVAL',?)", run.getExecutionProfile());
        login(7);
        var impact = service.impact(id, ref);
        assertEquals(1, impact.tenantBindingCount());
        assertEquals(1, impact.runs().size());
        service.retire(id, ref, new SkillDtos.Retirement("撤回平台版本", impact.hash()), true);
        assertEquals("CANCELLED", db.queryForObject("SELECT status FROM ai_agent_run WHERE id=11", String.class));
        tenant(10, 71);
        assertThrows(BusinessException.class, () -> catalog.teamPrompts(run, List.of(expert), json));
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

    /** 运行成本沿用试跑授权，平台权限不能生成租户草稿。预览不写入任一技能目录。 */
    @Test
    void generationRequiresScopeAndBothAuthorizationsAndDoesNotCreateSkills() {
        var factory = new ProxyFactory(new AiTenantSkillController(privateSkills));
        factory.setProxyTargetClass(true);
        factory.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var tenantApi = (AiTenantSkillController) factory.getProxy();
        var request = new SkillDtos.Generate("按业务日期汇总进度");
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", "", "ai:skill:query", "ai:skill:edit", "ai:skill:trial"));
        assertThrows(AccessDeniedException.class, () -> tenantApi.generate(request));
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> service.generate(request));
        tenant(2L, 9L);
        assertThrows(BusinessException.class, () -> service.generate(request));
        TenantContextHolder.setTenantId(3L);
        assertThrows(BusinessException.class, () -> privateSkills.generate(request));
        verifyNoInteractions(runtime);

        var proposal = new SkillCreatorAgent.Proposal("daily-progress", "进度汇总", "日常进度",
                List.of("按业务日期分组。", "归纳每天的进展。"));
        var content = new SkillDtos.Content("daily-progress", "进度汇总", "日常进度", "1. 按业务日期分组。\n2. 归纳每天的进展。");
        var result = new AgentOutcome<>(31L, AgentOutcome.Status.SUCCEEDED, proposal, List.of());
        when(runtime.runOn(eq(creator), eq("tenant"), any())).thenReturn(result);
        when(runtime.runOn(eq(creator), eq("platform"), any())).thenReturn(result);
        tenant(2L, 9L);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", "",
                "ai:tenant-skill:query", "ai:tenant-skill:trial", "ai:tenant-skill:edit"));
        assertEquals(content, tenantApi.generate(request).getData().value());
        assertEquals(0, privateSkills.page(null, null, 1, 10).total());
        login(7L);
        assertEquals(content, service.generate(request).value());
        assertEquals(0, service.page(null, null, 1, 10).total());
        long id = service.create(draft(0, content.instructions()));
        assertEquals(content.instructions(), service.detail(id).instructions());
        service.edit(id, draft(1, "1. 手动排版。 2. 保持同一行。"));
        assertEquals("1. 手动排版。 2. 保持同一行。", service.detail(id).instructions());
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
        assertThrows(AccessDeniedException.class, () -> api.generate(new SkillDtos.Generate("核对积压")));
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
