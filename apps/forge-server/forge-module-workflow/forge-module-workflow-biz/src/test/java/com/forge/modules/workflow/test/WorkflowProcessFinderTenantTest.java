package com.forge.modules.workflow.test;

import com.forge.common.exception.BusinessException;
import com.forge.common.utils.UserContext;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.ai.api.agent.AgentOutcome;
import com.forge.modules.ai.api.agent.AgentRuntime;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent.Facts;
import com.forge.modules.workflow.framework.ai.WorkflowProcessFinderAgent.Ranking;
import com.forge.modules.workflow.service.WfProcessFinderService;
import com.forge.modules.workflow.service.WfProcessFinderService.Candidate;
import com.forge.modules.workflow.service.WfProcessFinderService.Check;
import com.forge.modules.workflow.service.WfProcessFinderService.Request;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;

/** 使用真实租户拦截器和工作流数据表，模拟模型的序号回复和查找期间的授权变化。 */
class WorkflowProcessFinderTenantTest extends TenantEnabledTestBase {
    @Autowired private WfProcessFinderService finder;
    @Autowired private WorkflowProcessFinderAgent agent;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private AgentRuntime runtime;

    @BeforeEach
    void seed() {
        var caller = new UserContext();
        caller.setUserId(35L);
        caller.setAccountType(0);
        UserContext.set(caller);
        allowForms();
        jdbc.update("INSERT INTO wf_form(id,tenant_id,name,fields) VALUES(8801,1,'用品','私有字段')");
        deploy(8801, 1, "办公用品领用", 1, "[35]");
        deploy(8802, 1, "办公用品领用", 0, null);
        deploy(8803, 1, "办公用品领用", 1, "[135]");
        deploy(8804, 1, "仅主管可见", 2, null);
        deploy(8805, 2, "外租户专用", 0, null);
        deploy(8806, 1, "差旅报销", 0, null);
        deploy(8807, 1, "错误名单", 1, "bad");
        deploy(8808, 1, "已挂起流程", 0, null);
        deploy(8809, 1, "历史流程", 0, null);
        jdbc.update("UPDATE flw_process SET process_state=0 WHERE id=8808");
        jdbc.update("UPDATE flw_process SET process_state=2 WHERE id=8809");
        jdbc.update("UPDATE wf_process_ext SET form_id=8801 WHERE process_id=8801");
    }

    private void allowForms() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "35", null, List.of(new SimpleGrantedAuthority("workflow:form:query"))));
    }

    private void deploy(int id, int tenant, String name, int scope, String members) {
        jdbc.update("""
                INSERT INTO flw_process(id,tenant_id,create_id,create_by,create_time,process_key,process_name,use_scope)
                VALUES(?,?,'35','申请人',CURRENT_TIMESTAMP,?,?,?)
                """, id, String.valueOf(tenant), "key" + id, name, scope);
        jdbc.update("""
                INSERT INTO wf_process_ext(tenant_id,process_id,process_key,form_type,use_scope,use_scope_users,description,model_json)
                VALUES(?,?,?,10,?,?,'供申请人核对','内部流程图')
                """, tenant, id, "key" + id, scope, members);
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        UserContext.clear();
        jdbc.update("DELETE FROM wf_form WHERE id=8801");
        jdbc.update("DELETE FROM wf_process_ext WHERE process_id BETWEEN 8801 AND 8899");
        jdbc.update("DELETE FROM flw_process WHERE id BETWEEN 8801 AND 8899");
    }

    private void reply(Function<Facts, List<Integer>> answer) {
        doAnswer(invocation -> {
            Supplier<Facts> loader = invocation.getArgument(2);
            var facts = loader.get();
            agent.guard(facts).beforeModel().run();
            return new AgentOutcome<>(71L, AgentOutcome.Status.SUCCEEDED, new Ranking(answer.apply(facts)), List.of());
        }).when(runtime).runOn(eq(agent), eq("35"), any());
    }

    @Test
    void modelOnlyReceivesDistinctAuthorizedNamesAndReturnsEveryPermittedNamesake() {
        reply(facts -> {
            assertEquals(List.of("办公用品领用", "差旅报销"), facts.names());
            var input = agent.prepare(facts, null);
            assertTrue(input.tools().isEmpty());
            assertTrue(input.prompt().contains("我要给培训领用品"));
            for (String secret : List.of("key8801", "8801", "私有字段", "供申请人核对", "内部流程图", "[35]")) {
                assertFalse(input.prompt().contains(secret));
            }
            return List.of(1);
        });
        var result = finder.find(new Request("我要给培训领用品"));
        assertEquals(71L, result.runId());
        assertEquals(List.of("8801", "8802"), result.candidates().stream().map(Candidate::id).toList());
        assertEquals("供申请人核对", result.candidates().getFirst().description());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM flw_instance WHERE process_id=8801", Integer.class));
    }

    @Test
    void fullNameAndKeyStayLocalAndCheckDoesNotRevealInvalidIds() {
        assertEquals(2, finder.find(new Request(" 办公用品领用 ")).candidates().size());
        var result = finder.find(new Request("KEY8802"));
        assertNull(result.runId());
        assertEquals(List.of("8802"), result.candidates().stream().map(Candidate::id).toList());
        assertEquals(result.candidates(), finder.check(new Check(List.of(
                "8802", "8803", "8804", "8805", "8807", "8808", "8809", "9999", "8802"))));
        UserContext.get().setAccountType(1);
        assertEquals(3, finder.find(new Request("办公用品领用")).candidates().size());
        assertTrue(finder.check(new Check(List.of("8805", "8808", "8809"))).isEmpty());
        verifyNoInteractions(runtime);
    }

    @Test
    void rechecksScopeAfterModelAndBeforeSelectionWithoutRebindingOrdinals() {
        reply(facts -> {
            jdbc.update("UPDATE wf_process_ext SET use_scope_users='[135]' WHERE process_id=8801");
            jdbc.update("UPDATE flw_process SET process_state=0 WHERE id=8802");
            assertThrows(BusinessException.class, () -> agent.guard(facts).beforeModel().run());
            return List.of(1);
        });
        assertTrue(finder.find(new Request("培训要领用品")).candidates().isEmpty());
        assertTrue(finder.check(new Check(List.of("8801", "8802"))).isEmpty());
        jdbc.update("UPDATE wf_process_ext SET tenant_id=2 WHERE process_id=8806");
        assertTrue(finder.check(new Check(List.of("8806"))).isEmpty());
    }

    @Test
    void requiresActiveReadableFormAndCurrentTenant() {
        var check = new Check(List.of("8801", "8802"));
        SecurityContextHolder.clearContext();
        assertEquals("8802", finder.check(check).getFirst().id());
        allowForms();
        assertEquals(2, finder.check(check).size());
        jdbc.update("UPDATE wf_form SET status=1 WHERE id=8801");
        assertEquals(1, finder.check(check).size());
        jdbc.update("UPDATE wf_form SET status=0,tenant_id=2 WHERE id=8801");
        assertEquals(1, finder.check(check).size());
        jdbc.update("UPDATE wf_process_ext SET deleted=1 WHERE process_id=8802");
        assertTrue(finder.check(check).isEmpty());
        TenantContextHolder.setIgnore(true);
        assertThrows(BusinessException.class, () -> finder.find(new Request("办公用品领用")));
        TenantContextHolder.setIgnore(false);
        TenantContextHolder.setTenantId(2L);
        assertTrue(finder.check(check).isEmpty());
        TenantContextHolder.clear();
        assertThrows(BusinessException.class, () -> finder.check(check));
        verifyNoInteractions(runtime);
    }

    @Test
    void emptyScopeAndOversizedDirectoryNeverCallTheModel() {
        for (int i = 8810; i < 8860; i++) deploy(i, 1, "分组流程" + i, 0, null);
        var wide = finder.find(new Request("分组业务怎么办"));
        assertTrue(wide.candidates().isEmpty());
        assertTrue(wide.message().contains("关键词"));
        TenantContextHolder.setTenantId(3L);
        assertTrue(finder.find(new Request("我要给培训领用品")).candidates().isEmpty());
        verifyNoInteractions(runtime);
    }

    @Test
    void disabledAgentFallsBackLocallyWithoutLeakingErrorsOrBroadeningAccess() {
        doThrow(new BusinessException(403, "内部模型配置")).when(runtime).runOn(eq(agent), eq("35"), any());
        var result = finder.find(new Request("我要给培训领用品"));
        assertNull(result.runId());
        assertTrue(result.message().contains("关键词"));
        assertFalse(result.message().contains("内部模型配置"));
        assertEquals(List.of("8801", "8802"), result.candidates().stream().map(Candidate::id).toList());
        assertTrue(finder.find(new Request("仅主管可见")).candidates().isEmpty());
    }

    @Test
    void guardRestoresPreviousThreadContextEvenWhenScopeCheckThrows() {
        var facts = new Facts("说明", List.of("流程"), () -> {
            assertEquals(1L, TenantContextHolder.getTenantId());
            assertEquals(35L, UserContext.getCurrentUserId());
            assertFalse(TenantContextHolder.isIgnore());
            throw new BusinessException(409, "发起范围已变化");
        });
        var guard = agent.guard(facts);
        TenantContextHolder.setTenantId(2L);
        TenantContextHolder.setIgnore(true);
        var other = new UserContext();
        other.setUserId(52L);
        UserContext.set(other);
        SecurityContextHolder.clearContext();
        assertThrows(BusinessException.class, guard.beforeModel()::run);
        assertEquals(2L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
        assertEquals(52L, UserContext.getCurrentUserId());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void noMatchStaysEmptyAndInvalidOrdinalsNeverBecomeProcessIds() {
        reply(facts -> List.of());
        assertTrue(finder.find(new Request("去海边")).candidates().isEmpty());
        reply(facts -> List.of(2, 8802));
        var fallback = finder.find(new Request("我要给培训领用品"));
        assertTrue(fallback.message().contains("关键词"));
        assertEquals(List.of("8801", "8802"), fallback.candidates().stream().map(Candidate::id).toList());
        assertFalse(new Ranking(List.of(1, 1)).valid(2));
        assertFalse(new Ranking(List.of(0)).valid(2));
        assertFalse(new Ranking(List.of(1, 2, 3, 4, 5, 6)).valid(6));
    }

    @Test
    void searchesAcrossPagesWithoutSendingTheEntireLargeDirectory() {
        for (int i = 8810; i < 8860; i++) deploy(i, 1, "A组业务" + i, 0, null);
        reply(facts -> {
            assertEquals(List.of("差旅报销"), facts.names());
            return List.of(1);
        });
        assertEquals("8806", finder.find(new Request("如何报销出差费用")).candidates().getFirst().id());
    }
}
