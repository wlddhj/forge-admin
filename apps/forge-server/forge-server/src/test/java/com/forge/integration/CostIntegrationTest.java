package com.forge.integration;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.controller.admin.AiCostController;
import com.forge.modules.ai.cost.CostAdmission;
import com.forge.common.utils.UserContext;
import com.forge.framework.mybatis.config.MybatisPlusConfig;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.client.ModelHealthCache;
import com.forge.modules.ai.client.OpenAiChatModelFactory;
import com.forge.modules.ai.client.OpenAiCompatStreamClient;
import com.forge.modules.ai.client.SpringAiLlmClient;
import com.forge.modules.ai.client.StreamFrame;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.cost.CostAttribution;
import com.forge.modules.ai.cost.CostLedger;
import com.forge.modules.ai.cost.CostMeter;
import com.forge.modules.ai.cost.CostReports;
import com.forge.modules.ai.cost.CostScope;
import com.forge.modules.ai.dto.cost.Cost.Filter;
import com.forge.modules.ai.dto.cost.Cost.Origin;
import com.forge.modules.ai.dto.cost.Cost.Policy;
import com.forge.modules.ai.dto.cost.Cost.Resolve;
import com.forge.modules.ai.dto.request.ChatRequest;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentJobExecutionMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiCostBudgetMapper;
import com.forge.modules.ai.mapper.AiCostCallMapper;
import com.forge.modules.ai.mapper.AiCostPeriodMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.system.service.SysConfigService;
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
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 隔离库、真实租户插件与独立事务。只模拟模型网络，验证调用数、费用和身份边界。 */
class CostIntegrationTest {
    private static final Origin CHAT = new Origin(7L, 9L, "CHAT", null, null, null, null, List.of());
    private static final LocalDate MONTH = LocalDate.now(ZoneId.of("Asia/Shanghai")).withDayOfMonth(1);
    private CostLedger ledger;
    private AiCostCallMapper calls;
    private CostAdmission admission;
    private CostReports reports;
    private CostMeter meter;
    private JdbcTemplate db;
    private DataSourceTransactionManager transactions;

    @BeforeEach
    void setup() throws Exception {
        var data = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql"),
                new ClassPathResource("schedule-h2.sql"), new ClassPathResource("bot-pilot-h2.sql"),
                new ClassPathResource("ai-cost-h2.sql")).execute(data);
        db = new JdbcTemplate(data);
        transactions = new DataSourceTransactionManager(data);
        var tenants = new TenantProperties();
        tenants.setEnable(true);
        tenants.setIgnoreTables(Set.of("ai_model_config", "ai_agent_config"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(data);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        factory.setGlobalConfig(GlobalConfigUtils.defaults().setMetaObjectHandler(new MybatisPlusConfig(null).metaObjectHandler()));
        factory.setMapperLocations(new ClassPathResource("mapper/ai/AiCostCallMapper.xml"));
        var session = new SqlSessionTemplate(factory.getObject());
        for (var type : List.of(AiModelConfigMapper.class, AiAgentRunMapper.class, AiBotExecutionMapper.class,
                AiAgentJobExecutionMapper.class, AiCostPeriodMapper.class, AiCostBudgetMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        var scope = new CostScope(tenants);
        calls = session.getMapper(AiCostCallMapper.class);
        var periods = session.getMapper(AiCostPeriodMapper.class);
        var budgets = session.getMapper(AiCostBudgetMapper.class);
        var models = session.getMapper(AiModelConfigMapper.class);
        var attribution = new CostAttribution(session.getMapper(AiAgentRunMapper.class),
                session.getMapper(AiBotExecutionMapper.class), session.getMapper(AiAgentJobExecutionMapper.class), new JsonMapper());
        admission = new CostAdmission(budgets, periods);
        ledger = proxy(new CostLedger(calls, periods, budgets, models, attribution, scope));
        reports = proxy(new CostReports(scope, calls, budgets, periods, models));
        meter = new CostMeter(ledger, scope);
        login(7L, 9L);
    }

    private <T> T proxy(T target) {
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(transactions);
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(advice);
        @SuppressWarnings("unchecked") T result = (T) proxy.getProxy();
        return result;
    }

    private void login(long tenant, long userId) {
        var user = new UserContext();
        user.setUserId(userId);
        user.setTenantId(tenant);
        UserContext.set(user);
        TenantContextHolder.setTenantId(tenant);
    }

    @AfterEach
    void clear() {
        TenantContextHolder.clear();
        UserContext.clear();
        SecurityContextHolder.clearContext();
    }

    private Filter filter(String skill) {
        return new Filter(MONTH, 1, 20, null, null, null, null, null, null, null, null, skill, null, null, null, null);
    }

    @Test
    void concurrentReservationsRespectBothBudgetsAndRejectStaleEdits() throws Exception {
        var first = new Policy(0L, new BigDecimal("2.40"), 80, true, 0);
        ledger.configure(first);
        ledger.configure(new Policy(1L, new BigDecimal("1.20"), 80, true, 0));
        assertThatThrownBy(() -> ledger.configure(first)).isInstanceOf(BusinessException.class);
        var start = new CountDownLatch(1);
        var attempts = new ArrayList<Future<String>>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (int i = 0; i < 8; i++) attempts.add(pool.submit(() -> {
                start.await();
                return AgentApprovalQueue.withTenant(7L, () -> {
                    try {
                        return ledger.reserve(7, CHAT, 1, 100);
                    } catch (BusinessException denied) {
                        assertThat(denied.getCode()).isEqualTo(429);
                        return null;
                    }
                });
            }));
            start.countDown();
            int won = 0;
            for (var attempt : attempts) if (attempt.get() != null) won++;
            assertThat(won).isOne();
        }
        ledger.reserve(7, CHAT, 3, 100);
        assertThatThrownBy(() -> ledger.reserve(7, CHAT, 3, 100)).hasMessageContaining("租户");
        assertThat(reports.board().getFirst().warning()).isTrue();
        assertThatThrownBy(() -> admission.requireRoom(7)).hasMessageContaining("预算不足");
        assertThat(reports.tenant(filter(null)).summary().held()).isEqualByComparingTo("2.4");
        assertThat(reports.board().getFirst().reserved()).isEqualByComparingTo("2.4");
        ledger.configure(new Policy(0L, null, 70, false, 1));
        assertThat(reports.board().getFirst().amount()).isNull();
    }

    @Test
    void timeoutAndMissingPriceDoNotBecomeFreeOrChargeTwice() {
        String key = ledger.reserve(7, CHAT, 1, 100);
        ledger.sent(7, key);
        ledger.finish(7, key, null, null, 0, false, 3000);
        ledger.finish(7, key, 10L, 20L, 0, true, 3000);
        var pending = reports.tenant(filter(null)).records().getFirst();
        assertThat(pending.getAmount()).isNull();
        assertThat(pending.getState()).isEqualTo("PENDING");
        assertThat(reports.board().getFirst().reserved()).isEqualByComparingTo("1.2");
        var resolve = new Resolve(new BigDecimal("0.04"), "供应商流水 01");
        login(8, 9);
        assertThatThrownBy(() -> ledger.resolve(pending.getId(), resolve)).hasMessageContaining("不存在");
        assertThat(reports.tenant(filter(null)).summary().total()).isZero();
        login(7, 9);
        ledger.resolve(pending.getId(), resolve);
        assertThatThrownBy(() -> ledger.resolve(pending.getId(), resolve)).isInstanceOf(BusinessException.class);
        assertThat(reports.mine(filter(null)).records().getFirst().getResolveNote()).isNull();
        key = ledger.reserve(7, CHAT, 2, 100);
        ledger.sent(7, key);
        ledger.finish(7, key, 12L, 3L, 0, true, 1);
        assertThat(reports.tenant(filter(null)).summary().unpriced()).isOne();
        ledger.configure(new Policy(0L, BigDecimal.TEN, 50, true, 0));
        assertThatThrownBy(() -> ledger.reserve(7, CHAT, 1, 100)).hasMessageContaining("核对");
        ledger.resolve(reports.tenant(filter(null)).records().getFirst().getId(), resolve);
        assertThatThrownBy(() -> ledger.reserve(7, CHAT, 2, 100)).hasMessageContaining("单价");
        assertThat(reports.board().getFirst().spent()).isEqualByComparingTo("0.08");
        assertThat(reports.board().getFirst().reserved()).isZero();
        assertThat(reports.board().getFirst().pendingCount()).isZero();
    }

    /** 成员重复决策、失败、预留和重复回调按账单核对，恢复运行不分摊原运行费用。 */
    @Test
    void teamBillsMatchPersonalLedgerIncludingPendingAndReleasedCalls() {
        db.update("INSERT INTO ai_agent_config(id,agent_code,agent_name,graph_key) VALUES(42,'member','核对员','team')");
        db.update("INSERT INTO ai_agent_run(id,tenant_id,user_id,team_id) VALUES(12,7,9,5),(13,7,9,5)");
        var supervisor = new Origin(7L, 9L, "AGENT", null, 12L, null, null, List.of());
        var member = new Origin(7L, 9L, "AGENT", 42L, 12L, null, null, List.of());
        for (var target : List.of(supervisor, member, member)) {
            var key = ledger.reserve(7, target, 1, 100);
            ledger.sent(7, key);
            ledger.finish(7, key, 100L, 10L, 0, true, 10);
            ledger.finish(7, key, 100L, 10L, 0, true, 10);
        }
        var uncertain = ledger.reserve(7, member, 1, 100);
        ledger.sent(7, uncertain);
        ledger.finish(7, uncertain, null, null, 19, false, 100);
        ledger.finish(7, ledger.reserve(7, member, 1, 100), null, null, 0, false, 0);
        var mine = reports.mine(filter(null)).summary();
        var list = calls.teamBills(7, 9, 5, 12);
        assertThat(list).hasSize(2);
        var group = list.getFirst();
        var expert = list.getLast();
        assertThat(group.agentId()).isNull();
        assertThat(expert.name()).isEqualTo("核对员");
        assertThat(expert.total()).isEqualTo(4);
        assertThat(expert.actualCalls()).isEqualTo(3);
        assertThat(expert.inputTokens()).isEqualTo(200);
        assertThat(expert.outputTokens()).isEqualTo(20);
        assertThat(expert.estimated()).isOne();
        assertThat(expert.pending()).isOne();
        assertThat(group.spent().add(expert.spent())).isEqualByComparingTo(mine.spent());
        assertThat(expert.held()).isEqualByComparingTo(mine.held());
        assertThat(calls.teamBills(7, 9, 5, 13)).isEmpty();
        assertThat(calls.teamBills(7, 9, 6, 12)).isEmpty();
        assertThat(calls.teamBills(7, 10, 5, 12)).isEmpty();
        login(8, 9);
        assertThat(calls.teamBills(7, 9, 5, 12)).isEmpty();
    }

    @Test
    void approvalResumptionAndRetryUseOriginalSystemIdentityAndFrozenPrices() {
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,agent_id,parent_task_id,execution_profile)
                VALUES(12,7,0,42,15,'{"skills":[{"ref":"tenant:one@1"},{"ref":"tenant:one@1"},{"ref":"platform:two@2"}]}')
                """);
        db.update("""
                INSERT INTO ai_agent_job_execution(tenant_id,job_id,requester_id,window_time,attempt_no,trigger_type,
                state,run_id,deadline_time) VALUES(7,77,9,NOW(),2,'MANUAL','APPROVAL',12,NOW())
                """);
        var run = new Origin(7L, 9L, "AGENT", 42L, 12L, null, null, List.of());
        for (int attempt = 1; attempt <= 2; attempt++) {
            var key = ledger.reserve(7, run, 1, 100);
            ledger.sent(7, key);
            db.update("UPDATE ai_model_config SET input_price=3, price_time=NOW() WHERE id=1");
            ledger.finish(7, key, 100L, 10L, 0, true, 1);
            ledger.finish(7, key, 100L, 10L, 0, true, 1);
        }
        assertThat(reports.mine(filter(null)).summary().total()).isZero();
        var tenant = reports.tenant(filter("tenant:one@1"));
        assertThat(tenant.summary().actualCalls()).isEqualTo(2);
        assertThat(tenant.summary().spent()).isEqualByComparingTo("0.44");
        assertThat(reports.tenant(filter("tenant:one")).records()).isEmpty();
        assertThat(reports.board().getFirst().spent()).isEqualByComparingTo(tenant.summary().spent());
        assertThat(tenant.records()).allSatisfy(row -> {
            assertThat(row.getUserId()).isZero();
            assertThat(row.getTaskId()).isEqualTo(15L);
            assertThat(row.getJobId()).isEqualTo(77L);
            assertThat(row.getAttemptNo()).isEqualTo(2);
        });
        assertThat(tenant.records().getFirst().getPriceVersion()).isNotEqualTo(tenant.records().getLast().getPriceVersion());
        assertThatThrownBy(() -> reports.platform(MONTH, 0)).isInstanceOf(BusinessException.class);
        UserContext.get().setAccountType(2);
        assertThat(reports.platform(MONTH, 0).getFirst().spent()).isEqualByComparingTo("0.44");
    }

    @Test
    void abandonedBeforeSendReleasesButCancelledStreamRetainsHoldAndDoneSettlesOnce() {
        var request = new ChatRequest();
        request.setContent("测试");
        request.setMaxTokens(100);
        var model = new AiModelConfig();
        model.setId(1L);
        model.setModelCode("test");
        model.setApiEndpoint("https://test.invalid/v1");
        assertThatThrownBy(() -> meter.start(request, model, 100, () -> true)).isInstanceOf(BusinessException.class);
        assertThat(reports.board().getFirst().reserved()).isZero();
        var network = mock(OpenAiCompatStreamClient.class);
        when(network.stream(any())).thenAnswer(invocation -> {
            var outbound = invocation.getArgument(0, OpenAiCompatStreamClient.StreamRequest.class);
            outbound.beforeSend().run();
            return Flux.just(StreamFrame.content("12345"), StreamFrame.done(80L, 10L));
        });
        var settings = new AiModuleConfig();
        settings.setEnabled(true);
        var client = new SpringAiLlmClient(mock(OpenAiChatModelFactory.class), new JsonMapper(), null, null,
                settings, Runnable::run, Runnable::run, null, null, network, null, meter);
        var stream = client.streamFrames(request, model);
        login(8L, 10L);
        stream.take(1).blockLast();
        stream.takeUntil(frame -> frame.type() == StreamFrame.Type.DONE).blockLast();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo(8L);
        login(7L, 9L);
        var bills = reports.mine(filter(null));
        assertThat(bills.summary().actualCalls()).isEqualTo(2);
        assertThat(bills.summary().estimated()).isOne();
        assertThat(bills.summary().spent()).isEqualByComparingTo("0.1");
        assertThat(bills.summary().held()).isEqualByComparingTo("1.2");
        assertThat(bills.records().getLast().getState()).isEqualTo("RELEASED");
    }

    @Test
    void botOwnerAndOnlyCurrentTeamMemberSkillsAreCharged() {
        db.update("""
                INSERT INTO ai_agent_run(id,tenant_id,user_id,team_id,execution_profile)
                VALUES(13,7,6,3,'{"teamSkills":[{"agentId":"0","skills":[{"ref":"tenant:super@1"}]},
                {"agentId":"51","skills":[{"ref":"tenant:expert@2"}]}]}')
                """);
        db.update("""
                INSERT INTO ai_bot_execution(tenant_id,bot_id,owner_id,window_time,attempt_no,trigger_type,revision,
                state,budget_day,budget_state,daily_limit,run_id,deadline_time)
                VALUES(7,99,6,NOW(),1,'SCHEDULE',1,'RUNNING',CURRENT_DATE,'USED',8,13,NOW())
                """);
        var origin = new Origin(7L, 9L, "AGENT", 51L, 13L, null, null, List.of());
        var key = ledger.reserve(7, origin, 1, 100);
        ledger.sent(7, key);
        ledger.finish(7, key, 100L, 20L, 0, true, 300);
        assertThat(reports.mine(filter(null)).records()).isEmpty();
        login(7, 6);
        var row = reports.mine(filter("tenant:expert@2")).records().getFirst();
        assertThat(row.getBotId()).isEqualTo(99);
        assertThat(row.getSource()).isEqualTo("BOT");
        assertThat(row.getTeamId()).isEqualTo(3);
        assertThat(row.getAgentId()).isEqualTo(51);
        assertThat(reports.mine(filter("tenant:super@1")).records()).isEmpty();
    }

    @Test
    void controllerUsesLoginAndPermissionAndAcceptsMonthlyQuery() throws Exception {
        var proxy = new ProxyFactory(new AiCostController(reports, ledger));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        var api = (AiCostController) proxy.getProxy();
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("member", "n/a", "ai:cost:query"));
        assertThatThrownBy(() -> api.tenant(filter(null))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> api.budget(new Policy(0L, BigDecimal.ONE, 90, true, 0))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> api.platform(MONTH, 0)).isInstanceOf(AccessDeniedException.class);
        var key = ledger.reserve(7, CHAT, 1, 100);
        ledger.sent(7, key);
        ledger.finish(7, key, 100L, 10L, 0, true, 1);
        var mvc = MockMvcBuilders.standaloneSetup(api).build();
        var result = mvc.perform(get("/ai/cost/mine").param("month", MONTH.toString()).param("pageNum", "1")
                .param("pageSize", "20").param("userId", "0").param("tenantId", "8"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(new JsonMapper().readTree(result).path("data").path("records").get(0).path("userId").asLong()).isEqualTo(9);
        var spoofed = new JsonMapper().readValue(
                "{\"content\":\"test\",\"costOrigin\":{\"tenantId\":8,\"userId\":1}}", ChatRequest.class);
        assertThat(spoofed.getCostOrigin()).isNull();
    }

    @Test
    void staleReservationsNeedExplicitReviewAndDoNotMoveToTheNextMonth() {
        var key = ledger.reserve(7, CHAT, 1, 100);
        var id = reports.tenant(filter(null)).records().getFirst().getId();
        var release = new Resolve(BigDecimal.ZERO, "进程中断，确认未发送");
        assertThatThrownBy(() -> ledger.resolve(id, release)).isInstanceOf(BusinessException.class);
        db.update("UPDATE ai_cost_call SET create_time = ? WHERE id = ?", MONTH.minusMonths(1).atStartOfDay(), id);
        ledger.resolve(id, release);
        assertThatThrownBy(() -> ledger.sent(7, key)).isInstanceOf(BusinessException.class);
        assertThat(reports.board().getFirst().reserved()).isZero();

        var after = ledger.reserve(7, CHAT, 1, 100);
        ledger.sent(7, after);
        db.update("UPDATE ai_cost_call SET month_start = ? WHERE call_key = ?", MONTH.minusMonths(1), after);
        db.update("UPDATE ai_cost_period SET month_start = ?", MONTH.minusMonths(1));
        ledger.finish(7, after, 10L, 2L, 0, true, 300);
        assertThat(reports.board().getFirst().spent()).isZero();
        assertThat(db.queryForObject("SELECT spent FROM ai_cost_period WHERE model_id=0", BigDecimal.class))
                .isEqualByComparingTo("0.014");
    }

    @Test
    void actualFailoverBillsEachDispatchedModelAndBudgetRejectionNeverReachesTransport() {
        var request = new ChatRequest();
        request.setCostOrigin(new Origin(7L, 9L, "EVALUATION", 22L, null, 17L, 88L, List.of("tenant:billing@2")));
        request.setContent("合成样本");
        request.setMaxTokens(100);
        var primary = model(1, "primary");
        var secondary = model(3, "fallback");
        var models = mock(AiModelConfigMapper.class);
        when(models.selectList(any())).thenReturn(List.of(secondary));
        var sent = new ArrayList<String>();
        var network = mock(OpenAiCompatStreamClient.class);
        when(network.stream(any())).thenAnswer(invocation -> {
            var outbound = invocation.getArgument(0, OpenAiCompatStreamClient.StreamRequest.class);
            outbound.beforeSend().run();
            sent.add(outbound.url());
            if (sent.size() == 1) return Flux.error(new IllegalStateException("timeout"));
            return Flux.just(StreamFrame.content("ok"), StreamFrame.done(30L, 10L));
        });
        var settings = new AiModuleConfig();
        settings.setEnabled(true);
        var client = new SpringAiLlmClient(mock(OpenAiChatModelFactory.class), new JsonMapper(), models,
                mock(SysConfigService.class), settings, Runnable::run, Runnable::run, mock(ModelHealthCache.class),
                mock(AiMetrics.class), network, null, meter);
        assertThat(client.chatForDecision(request, primary, null, null).getModelId()).isEqualTo(3L);
        var bills = reports.mine(filter("tenant:billing@2"));
        assertThat(bills.records()).extracting("modelId").containsExactly(3L, 1L);
        assertThat(bills.records()).extracting("batchId").containsOnly(88L);
        assertThat(bills.summary().pending()).isOne();
        assertThat(bills.summary().held()).isEqualByComparingTo("1.2");
        assertThat(bills.summary().spent()).isEqualByComparingTo("0.05");
        ledger.configure(new Policy(0L, BigDecimal.ONE, 80, true, 0));
        assertThatThrownBy(() -> client.chatForDecision(request, primary, null, null)).hasMessageContaining("预算不足");
        assertThat(sent).hasSize(2);
        assertThat(reports.board().getFirst().reserved()).isEqualByComparingTo("1.2");
    }

    private AiModelConfig model(long id, String code) {
        var model = new AiModelConfig();
        model.setId(id);
        model.setModelCode(code);
        model.setModelName(code);
        model.setApiEndpoint("https://test.invalid/v1");
        return model;
    }
}
