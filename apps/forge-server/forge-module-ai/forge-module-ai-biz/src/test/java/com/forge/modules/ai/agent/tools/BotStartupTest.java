package com.forge.modules.ai.agent.tools;

import com.forge.common.utils.CryptoUtils;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.modules.ai.agent.bot.BotAccess;
import com.forge.modules.ai.agent.bot.BotQueue;
import com.forge.modules.ai.agent.bot.BotReportDelivery;
import com.forge.modules.ai.agent.bot.BotSchedule;
import com.forge.modules.ai.agent.bot.BotTemplateRegistry;
import com.forge.modules.ai.agent.bot.BotWorker;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.agent.command.AgentOperationService;
import com.forge.modules.ai.agent.job.JobAccess;
import com.forge.modules.ai.agent.kernel.AgentApprovalQueue;
import com.forge.modules.ai.agent.kernel.AgentCatalog;
import com.forge.modules.ai.agent.mcp.BotMcpGateway;
import com.forge.modules.ai.agent.mcp.McpService;
import com.forge.modules.ai.agent.schedule.ScheduleClock;
import com.forge.modules.ai.agent.skill.AgentSkillCatalog;
import com.forge.modules.ai.agent.task.AgentTaskActor;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.ai.config.AiMetrics;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiAgentOperationMapper;
import com.forge.modules.ai.mapper.AiAgentRunMapper;
import com.forge.modules.ai.mapper.AiAgentRunStepMapper;
import com.forge.modules.ai.mapper.AiAgentTeamMapper;
import com.forge.modules.ai.mapper.AiAgentTodoMapper;
import com.forge.modules.ai.mapper.AiBotExecutionMapper;
import com.forge.modules.ai.mapper.AiBotIdentityMapper;
import com.forge.modules.ai.mapper.AiBotMapper;
import com.forge.modules.ai.mapper.AiBotReportMapper;
import com.forge.modules.ai.mapper.AiMcpMapper;
import com.forge.modules.ai.mapper.AiMcpServiceMapper;
import com.forge.modules.ai.service.AiChatService;
import com.forge.modules.ai.service.impl.AiAgentRunServiceImpl;
import com.forge.modules.system.api.tenant.TenantApi;
import com.forge.modules.system.service.SysUserService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 使用真实 Spring 构造器和集合注入装配工具、待办、汇报、岗位与 MCP，启动期间不连接数据库或远端。 */
class BotStartupTest {
    @Test
    void toolsReportsAndMcpWorkerStartWithoutCircularReferences() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getDefaultListableBeanFactory().setAllowCircularReferences(false);
            // 保留依赖环上所有生产 Bean，避免手工 new 或模拟注册表掩盖构造器循环。
            context.register(ToolRegistry.class, MyTodosTool.class, AiAgentRunServiceImpl.class,
                    AgentOperationService.class, BotReportDelivery.class, BotAccess.class, BotTemplateRegistry.class,
                    AgentCatalog.class, GitHubProjectAgent.class, BotWorker.class, BotSchedule.class,
                    ScheduleClock.class, AssistantToolAccess.class, AiMetrics.class, TenantProperties.class);
            context.scan(McpService.class.getPackageName());
            context.registerBean(ObjectMapper.class, () -> new ObjectMapper());
            for (var type : List.of(AiAgentConfigMapper.class, AiAgentOperationMapper.class, AiAgentRunMapper.class,
                    AiAgentRunStepMapper.class, AiAgentTeamMapper.class, AiAgentTodoMapper.class, AiBotExecutionMapper.class,
                    AiBotIdentityMapper.class, AiBotMapper.class, AiBotReportMapper.class, AiMcpMapper.class,
                    AiMcpServiceMapper.class, AiChatService.class, AgentApprovalQueue.class, AgentSkillCatalog.class,
                    AgentAccessPolicy.class, AgentTaskActor.class, AgentRuntime.class, JobAccess.class, BotQueue.class,
                    CryptoUtils.class, TenantApi.class, SysUserService.class)) {
                context.getBeanFactory().registerSingleton(type.getSimpleName(), mock(type));
            }

            context.refresh();

            assertTrue(context.getBean(ToolRegistry.class).registeredConversationTools()
                    .contains(context.getBean(MyTodosTool.class)));
            assertNotNull(context.getBean(BotMcpGateway.class));
            assertNotNull(context.getBean(BotWorker.class));
        }
    }
}
