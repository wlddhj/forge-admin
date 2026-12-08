package com.forge.integration;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.forge.common.utils.UserContext;
import com.forge.framework.localcache.LocalCaches;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.framework.tenant.core.db.TenantDatabaseInterceptor;
import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.ai.agent.AgentProperties;
import com.forge.modules.ai.agent.graph.ConversationalAssistantGraph;
import com.forge.modules.ai.agent.graph.DecisionJsonParser;
import com.forge.modules.ai.agent.graph.MultimodalSupport;
import com.forge.modules.ai.agent.graph.PromptBudgeter;
import com.forge.modules.ai.agent.graph.ToolParallelExecutor;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.kernel.AgentGraphRegistry;
import com.forge.modules.ai.agent.kernel.AgentGraphRunner;
import com.forge.modules.ai.agent.kernel.AgentRuntimeImpl;
import com.forge.modules.ai.agent.tools.TableColumnSchemaCache;
import com.forge.modules.ai.agent.tools.TableSchemaInspector;
import com.forge.modules.ai.agent.tools.ToolRegistry;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.client.LlmClient;
import com.forge.modules.ai.client.NativeToolCalling;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.config.AiModuleConfig;
import com.forge.modules.ai.dto.response.ChatResponse;
import com.forge.modules.ai.entity.AiModelConfig;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiModelConfigMapper;
import com.forge.modules.ai.service.AiModelResolver;
import com.forge.modules.workflow.framework.ai.WorkflowDiagnosisAgentAdapter;
import com.forge.modules.workflow.service.InstanceDiagnosisAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 以真实编排、持久化运行和确定性模型响应验证流程诊断接入。 */
public class BusinessAgentIntegrationTest {
    private static final long REQUESTER = 71;
    private static final long TENANT = 7;
    private final TenantProperties tenants = new TenantProperties();
    private final LlmClient llm = mock(LlmClient.class);
    private final JsonMapper json;
    private JdbcTemplate jdbc;
    private AiAgentRunMapper runs;
    private AiAgentTodoMapper todos;
    private WorkflowDiagnosisAgentAdapter diagnosis;

    public BusinessAgentIntegrationTest() {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        json = builder.build();
    }

    @BeforeEach
    void prepare() throws Exception {
        login(REQUESTER, TENANT);
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("agent-approval-h2.sql")).execute(ds);
        jdbc = new JdbcTemplate(ds);
        tenants.setIgnoreTables(Set.of("ai_agent_config"));
        var plugin = new MybatisPlusInterceptor();
        plugin.addInnerInterceptor(new TenantLineInnerInterceptor(new TenantDatabaseInterceptor(tenants)));
        plugin.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(new MybatisConfiguration());
        factory.setPlugins(plugin);
        var session = new SqlSessionTemplate(factory.getObject());
        for (Class<?> type : List.of(AiAgentConfigMapper.class, AiAgentRunMapper.class,
                AiAgentTodoMapper.class, AiAgentRunStepMapper.class)) {
            session.getConfiguration().addMapper(type);
        }
        todos = session.getMapper(AiAgentTodoMapper.class);
        runs = session.getMapper(AiAgentRunMapper.class);
        var configs = session.getMapper(AiAgentConfigMapper.class);
        var steps = session.getMapper(AiAgentRunStepMapper.class);
        var beans = new StaticListableBeanFactory();
        diagnosis = new WorkflowDiagnosisAgentAdapter(beans.getBeanProvider(AgentRuntime.class));
        var catalog = new AgentCatalog(List.of(diagnosis), configs, json);
        catalog.run(null);
        var runner = graph(configs, steps);
        var runtime = new AgentRuntimeImpl(configs, runner, tenants, json, catalog, null);
        beans.addBean("runtime", runtime);
    }

    private AgentGraphRunner graph(AiAgentConfigMapper configs, AiAgentRunStepMapper steps) {
        var props = new AgentProperties();
        var parser = new DecisionJsonParser(json);
        var multimodal = new MultimodalSupport(llm, parser, props, new LocalCaches(), mock(AiMetrics.class));
        var module = new AiModuleConfig();
        var graph = new ConversationalAssistantGraph(llm, json, parser, multimodal, mock(TableSchemaInspector.class),
                mock(TableColumnSchemaCache.class), new PromptBudgeter(props), mock(NativeToolCalling.class),
                Runnable::run, Runnable::run, new ToolParallelExecutor(Runnable::run, Runnable::run, json), module);
        var models = mock(AiModelConfigMapper.class);
        var model = new AiModelConfig();
        model.setId(9L);
        model.setStatus(1);
        model.setModelType("text");
        model.setModelName("验收模型");
        when(models.selectOne(any())).thenReturn(model);
        return new AgentGraphRunner(new AgentGraphRegistry(List.of(graph)), new ToolRegistry(List.of()), props,
                null, configs, runs, steps, todos, null, models, null, null, json, null, new AiModelResolver(models, module));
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

    @AfterEach
    void clear() {
        UserContext.clear();
        TenantContextHolder.clear();
        SecurityContextHolder.clearContext();
        if (jdbc != null) { jdbc.execute("SHUTDOWN"); }
    }

    private ChatResponse response(Map<String, Object> decision) {
        var response = new ChatResponse();
        response.setSuccess(true);
        response.setContent(json.writeValueAsString(decision));
        return response;
    }

    @Test
    void workflowReadsScopedEvidenceAndUsesTheSameTypedRuntime() {
        var scope = new InstanceDiagnosisAgent.Scope(REQUESTER, TENANT, "42");
        var evidence = new InstanceDiagnosisAgent.Evidence(Map.of("reference", "D1"), "领域证据", "一条失败投递");
        var read = response(Map.of("action", "tool", "calls", List.of(Map.of("tool", "TERMINAL_DELIVERIES", "args", Map.of()))));
        var valid = response(Map.of("action", "final", "answer", "{\"focus\":\"DELIVERY_FAILED\",\"evidence\":[\"D1\"]}"));
        var invalid = response(Map.of("action", "final", "answer", "{}"));
        when(llm.chatForDecision(any(), any(), any(), any(), any(Duration.class))).thenReturn(read, valid, read, invalid);
        var success = diagnosis.investigate(scope, tool -> evidence);
        assertEquals(InstanceDiagnosisAgent.Focus.DELIVERY_FAILED, success.conclusion().focus());
        assertEquals(List.of("D1"), success.conclusion().references());
        assertEquals("SUCCEEDED", runs.selectById(success.runId()).getStatus());
        var fallback = diagnosis.investigate(scope, tool -> evidence);
        assertNull(fallback.conclusion());
        assertEquals(evidence, fallback.observations().getFirst().evidence());
        assertEquals("INVALID_OUTPUT", runs.selectById(fallback.runId()).getStatus());
    }
}
