package com.forge.integration;

import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.agent.bot.BotTemplateDraftService;
import com.forge.modules.ai.agent.bot.GitHubProjectAgent;
import com.forge.modules.ai.controller.admin.BotTemplateDraftController;
import com.forge.modules.ai.dto.agent.BotDtos.Settings;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Rules;
import com.forge.modules.ai.dto.agent.BotTemplateDrafts.Save;
import com.forge.modules.ai.mapper.AiAgentConfigMapper;
import com.forge.modules.ai.mapper.AiBotTemplateDraftMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import tools.jackson.core.JacksonException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;

/** 用真实方法鉴权、事务与租户拦截器验证草稿边界。旧岗位、外部工具与模型都不参与设计。 */
class BotTemplateDraftIntegrationTest extends ScheduleTestSupport {
    private static final String CENTER = "ai:automation:query";
    private static final String BOT = "ai:bot:query";
    private static final String READ = "ai:bot-template:query";
    private static final String EDIT = "ai:bot-template:edit";
    private static final String DELETE = "ai:bot-template:delete";
    private static final String FLOW = "workflow:instance:list";
    private static final String GITHUB = GitHubProjectAgent.CODE;
    private static final String[] ALL = { CENTER, BOT, READ, EDIT, DELETE, FLOW, "ai:bot:edit", "ai:bot:identity",
            "ai:mcp:query", "ai:mcp:manage" };
    private BotTemplateDraftController drafts;

    @BeforeEach
    void setupDrafts() {
        jdbc.execute("""
                CREATE TABLE ai_bot_template_draft (
                    id bigint NOT NULL AUTO_INCREMENT PRIMARY KEY, tenant_id bigint NOT NULL,
                    template_name varchar(80) NOT NULL, description varchar(300) NOT NULL, source_code varchar(50) NOT NULL,
                    rules_json text NOT NULL, revision int NOT NULL, create_by bigint, update_by bigint,
                    create_time datetime NOT NULL, update_time datetime NOT NULL, deleted bigint NOT NULL DEFAULT 0,
                    UNIQUE (tenant_id, template_name, deleted)
                )
                """);
        session.getConfiguration().addMapper(AiBotTemplateDraftMapper.class);
        var manager = transactional(new BotTemplateDraftService(access, session.getMapper(AiAgentConfigMapper.class),
                session.getMapper(AiBotTemplateDraftMapper.class)));
        var secured = new ProxyFactory(new BotTemplateDraftController(manager));
        secured.setProxyTargetClass(true);
        secured.addAdvice(AuthorizationManagerBeforeMethodInterceptor.preAuthorize());
        drafts = (BotTemplateDraftController) secured.getProxy();
        login(REQUESTER, TENANT, ALL);
    }

    private Save ranking(String name, int revision) {
        return new Save(name, "流程抽查", CODE,
                new Rules(5, 20, 50, List.of(), "检查首位是否超标", "", true, true, false), revision);
    }

    private Save sample(String... tools) {
        return new Save("项目抽查", "", GITHUB,
                new Rules(null, null, null, List.of(tools), "核对是否有记录", "项目巡检", false, true, true), 0);
    }

    @Test
    void copyAndEditStayInTheSharedDraftDirectory() {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_config", Integer.class);
        var first = drafts.create(ranking(" 日报% ", 0)).getData();
        var detail = drafts.detail(first).getBody().getData();
        assertEquals(ranking("日报%", 1), detail);
        var copy = drafts.create(new Save("副本", "", detail.sourceCode(), detail.rules(), 0)).getData();
        login(72L, TENANT, ALL);
        drafts.edit(copy, ranking("日报二", 1));
        var page = drafts.list("日报", 1, 1).getBody().getData();
        assertEquals(2L, page.total());
        assertEquals(copy.longValue(), page.list().getFirst().id());
        assertEquals(2, page.list().getFirst().revision());
        assertEquals(first.longValue(), drafts.list("%", 1, 10).getBody().getData().list().getFirst().id());
        assertFalse(json.writeValueAsString(page.list()).contains("检查首位"));
        assertEquals(72L, jdbc.queryForObject("SELECT update_by FROM ai_bot_template_draft WHERE id=?", Long.class, copy));
        assertEquals(detail, drafts.detail(first).getBody().getData());
        assertEquals(2, api.templates().getData().size());
        assertThrows(BusinessException.class, () -> api.create(new Settings("误调度", first.toString(), "09:00",
                24, null, null, 2, 0, null, null)));
        assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_config", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot_execution", Integer.class));
        verifyNoInteractions(llm, github, serviceIdentities);
    }

    @Test
    void staleUpdatesAndDeletesCannotOverwriteOrRemoveAnotherRevision() {
        var key = drafts.create(ranking("日报", 0)).getData();
        assertThrows(BusinessException.class, () -> drafts.create(ranking("日报", 0)));
        assertThrows(BusinessException.class, () -> drafts.create(ranking("新建", 1)));
        drafts.edit(key, ranking("更新", 1));
        assertEquals(409, assertThrows(BusinessException.class, () -> drafts.edit(key, ranking("旧表单", 1))).getCode());
        assertEquals(409, assertThrows(BusinessException.class, () -> drafts.remove(key, 1)).getCode());
        drafts.remove(key, 2);
        assertEquals(404, assertThrows(BusinessException.class, () -> drafts.detail(key)).getCode());
        var next = drafts.create(ranking("更新", 0)).getData();
        drafts.remove(next, 1);
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM ai_bot_template_draft WHERE deleted=id", Integer.class));
        assertEquals(0L, drafts.list("", 1, 20).getBody().getData().total());
    }

    @Test
    void tenantAndButtonPermissionsConstrainEveryOperation() {
        var key = drafts.create(ranking("租户共享", 0)).getData();
        login(REQUESTER, 8L, ALL);
        assertEquals(0L, drafts.list("", 1, 20).getBody().getData().total());
        assertEquals(404, assertThrows(BusinessException.class, () -> drafts.detail(key)).getCode());
        assertThrows(BusinessException.class, () -> drafts.edit(key, ranking("伪造", 1)));
        assertThrows(BusinessException.class, () -> drafts.remove(key, 1));
        drafts.create(ranking("租户共享", 0));
        TenantContextHolder.setTenantId(7L);
        assertThrows(BusinessException.class, () -> drafts.list("", 1, 20));
        login(REQUESTER, TENANT, CENTER, BOT, FLOW, EDIT);
        assertThrows(AccessDeniedException.class, () -> drafts.list("", 1, 20));
        assertThrows(AccessDeniedException.class, () -> drafts.edit(key, ranking("伪造", 1)));
        login(REQUESTER, TENANT, CENTER, BOT, FLOW, READ);
        assertEquals("租户共享", drafts.detail(key).getBody().getData().name());
        assertThrows(AccessDeniedException.class, () -> drafts.create(ranking("伪造", 0)));
        assertThrows(AccessDeniedException.class, () -> drafts.remove(key, 1));
        login(REQUESTER, TENANT, READ, EDIT, BOT, FLOW);
        assertThrows(AccessDeniedException.class, () -> drafts.detail(key));
    }

    @Test
    void disabledAgentsAndRevokedSourcePermissionsHideEvenPreviouslySavedDrafts() {
        var key = drafts.create(sample("list_issues", "list_commits")).getData();
        var local = drafts.create(ranking("本地", 0)).getData();
        assertEquals(List.of("list_issues", "list_commits"), drafts.detail(key).getBody().getData().rules().tools());
        login(REQUESTER, TENANT, CENTER, BOT, READ, EDIT, DELETE, FLOW);
        assertEquals(1L, drafts.list("", 1, 20).getBody().getData().total());
        assertThrows(BusinessException.class, () -> drafts.detail(key));
        assertThrows(BusinessException.class, () -> drafts.edit(key, ranking("转本地", 1)));
        assertThrows(BusinessException.class, () -> drafts.create(sample("list_issues")));
        assertThrows(BusinessException.class, () -> drafts.remove(key, 1));
        jdbc.update("INSERT INTO ai_agent_access(tenant_id, agent_id, user_id, grants_json, revision, deleted) "
                + "SELECT 7,id,0,'[]',1,0 FROM ai_agent_config WHERE agent_code=?", CODE);
        assertThrows(BusinessException.class, () -> drafts.detail(local));
        login(REQUESTER, TENANT, ALL);
        jdbc.update("UPDATE ai_agent_config SET status=0 WHERE agent_code=?", GITHUB);
        assertTrue(drafts.list("", 1, 20).getBody().getData().sources().isEmpty());
        assertThrows(BusinessException.class, () -> drafts.detail(key));
        verifyNoInteractions(llm, github, serviceIdentities);
    }

    @Test
    void sourceParametersAndOutputAreAllowListed() {
        for (var invalid : List.of(sample(), sample("issue_read"), sample("list_commits", "list_commits"),
                ranking("https://example.com", 0), ranking("SELECT * FROM users", 0),
                new Save("冒充", "", "unknown", ranking("x", 0).rules(), 0),
                new Save("混用", "", GITHUB, ranking("x", 0).rules(), 0),
                new Save("混用", "", CODE, sample("list_issues").rules(), 0))) {
            assertThrows(BusinessException.class, () -> drafts.create(invalid));
        }
        for (var bad : List.of(new Rules(11, null, null, List.of(), "核对", "", true, true, true),
                new Rules(5, 20, 20, List.of(), "核对", "", true, true, true),
                new Rules(5, 20, null, List.of(), "核对", "", true, true, true),
                new Rules(5, null, null, List.of(), "核对", "", false, false, false))) {
            assertThrows(BusinessException.class, () -> drafts.create(new Save("非法", "", CODE, bad, 0)));
        }
        // 与实际浏览器相同的请求反序列化，拒绝未声明的执行字段。
        var body = json.writeValueAsString(ranking("检查", 0));
        assertThrows(JacksonException.class, () -> json.readValue(body.replaceFirst("\\{", "{\"tenantId\":8,"), Save.class));
        assertThrows(JacksonException.class, () -> json.readValue(body.replace("\"topN\":", "\"url\":\"x\",\"topN\":"), Save.class));
        assertEquals(0L, drafts.list("", 1, 20).getBody().getData().total());
    }
}
