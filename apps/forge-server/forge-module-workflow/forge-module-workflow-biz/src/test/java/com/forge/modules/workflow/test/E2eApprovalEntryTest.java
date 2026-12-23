package com.forge.modules.workflow.test;

import com.aizuda.bpm.engine.core.enums.ActorType;
import com.aizuda.bpm.engine.core.enums.TaskType;
import com.aizuda.bpm.engine.entity.FlwInstance;
import com.forge.common.exception.BusinessException;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.workflow.dto.task.TaskCompleteRequest;
import com.forge.modules.workflow.dto.task.TaskSignCreateRequest;
import com.forge.modules.workflow.dto.task.TaskTransferRequest;
import com.forge.modules.workflow.service.WfApprovalEntryService;
import com.forge.modules.workflow.service.WfTaskService;
import com.forge.modules.workflow.service.bizview.WfBizViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** 真实引擎和租户拦截器验证编号分流，业务模块的反向绑定检查由桩提供。 */
class E2eApprovalEntryTest extends TenantEnabledTestBase {
    private static final String KEY = "project:42";
    @Autowired private WfApprovalEntryService entries;
    @Autowired private WfTaskService taskService;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private WfBizViewService bizViews;

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    private void login(String id, boolean canComplete) {
        var permissions = AuthorityUtils.createAuthorityList("workflow:instance:query", "workflow:task:query");
        if (canComplete) permissions.addAll(AuthorityUtils.createAuthorityList("workflow:task:complete"));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(id, "-", permissions));
    }

    private Long start(int mode) {
        Long process = deploy("""
                {"name":"业务审批","key":"entry_%d","nodeConfig":{"nodeName":"开始","nodeKey":"start","type":0,
                 "childNode":{"nodeName":"复核","nodeKey":"check","type":1,"setType":1,"examineMode":%d,
                   "nodeAssigneeList":[{"id":"2","name":"乙"},{"id":"3","name":"丙"}]}}}
                """.formatted(mode, mode));
        return startProcess(process);
    }

    private Long startProcess(Long process) {
        Long id = flowLongEngine.startInstanceById(process, user(1L, "甲"), null, false, node -> {}, () -> {
            FlwInstance instance = FlwInstance.of(KEY);
            instance.setInstanceNo("SP-42");
            return instance;
        }).orElseThrow().getId();
        when(bizViews.canOpenApprovalEntry(KEY, id)).thenReturn(true);
        return id;
    }

    private Long startTwoSteps() {
        return startProcess(deploy("""
                {"name":"分步审批","key":"entry_steps","nodeConfig":{"nodeName":"开始","nodeKey":"start","type":0,
                 "childNode":{"nodeName":"经理","nodeKey":"manager","type":1,"setType":1,"examineMode":3,
                   "nodeAssigneeList":[{"id":"2","name":"乙"}],
                   "childNode":{"nodeName":"财务","nodeKey":"finance","type":1,"setType":1,"examineMode":3,
                     "rejectStrategy":2,"nodeAssigneeList":[{"id":"3","name":"丙"}]}}}}
                """));
    }

    @Test
    void transferRevokesOldOwnerAndNewOwnerCanCompleteFromBusinessPage() {
        Long id = startTwoSteps();
        login("2", true);
        String task = entries.resolve(id, KEY).tasks().getFirst().taskId();
        assertTrue(taskService.getTaskById(task).isAssignedToMe());
        TaskTransferRequest transfer = new TaskTransferRequest();
        transfer.setApprovalBusinessKey(KEY);
        transfer.setTransferUserId(3L);
        taskService.transferTask(task, transfer);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        TaskCompleteRequest approve = new TaskCompleteRequest();
        approve.setApprovalBusinessKey(KEY);
        approve.setComment("同意");
        assertThrows(BusinessException.class, () -> taskService.approveTask(task, approve));
        login("3", true);
        taskService.approveTask(entries.resolve(id, KEY).tasks().getFirst().taskId(), approve);
        assertEquals("财务", entries.resolve(id, KEY).tasks().getFirst().taskName());
    }

    @Test
    void parallelSignAddsInitiatorAsPersonalApprover() {
        Long id = startTwoSteps();
        login("2", true);
        TaskSignCreateRequest sign = new TaskSignCreateRequest();
        sign.setType("parallel");
        sign.setUserIds(List.of("1"));
        sign.setApprovalBusinessKey(KEY);
        taskService.signCreateTask(entries.resolve(id, KEY).tasks().getFirst().taskId(), sign);
        login("1", true);
        assertEquals("经理", entries.resolve(id, KEY).tasks().getFirst().taskName());
    }

    @Test
    void returnToPreviousReviewerRestoresPersonalApproval() {
        Long id = startTwoSteps();
        flowLongEngine.executeTask(activeTasks(id).getFirst().getId(), user(2L, "乙"), null);
        login("2", true);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        flowLongEngine.executeJumpTask(activeTasks(id).getFirst().getId(), "manager", user(3L, "丙"), null, TaskType.rejectJump);
        var returned = activeTasks(id).getFirst();
        assertEquals(1, entries.resolve(id, KEY).tasks().size(), "退回类型 " + returned.getTaskType());
    }

    @Test
    void returnToStartIsResubmissionNotApproval() {
        Long id = startTwoSteps();
        flowLongEngine.executeJumpTask(activeTasks(id).getFirst().getId(), "start", user(2L, "乙"), null, TaskType.rejectJump);
        login("1", true);
        var returned = activeTasks(id).getFirst();
        assertEquals("start", returned.getTaskKey());
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty(), "发起人补交参与方式 " + returned.getPerformType());
    }

    @Test
    void delegateAndReturnFollowCurrentAssignee() {
        Long id = startTwoSteps();
        Long first = activeTasks(id).getFirst().getId();
        flowLongEngine.taskService().delegateTask(first, user(2L, "乙"), user(3L, "丙"));
        login("3", true);
        assertEquals(1, entries.resolve(id, KEY).tasks().size());
        flowLongEngine.taskService().resolveTask(first, user(3L, "丙"));
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        login("2", true);
        assertEquals(1, entries.resolve(id, KEY).tasks().size());
    }

    @Test
    void onlyClaimedRoleTaskIsAPersonalApproval() {
        Long id = startTwoSteps();
        Long task = activeTasks(id).getFirst().getId();
        jdbc.update("INSERT INTO sys_role (id, role_name, role_code) VALUES (66, '审核组', 'reviewer')");
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (2, 66)");
        jdbc.update("UPDATE flw_task_actor SET actor_type = ?, actor_id = '66' WHERE instance_id = ?",
                ActorType.role.getValue(), id);
        login("2", true);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        flowLongEngine.taskService().claimRole(task, user(2L, "乙"));
        assertEquals(1, entries.resolve(id, KEY).tasks().size());
    }

    @Test
    void rejectionToPreviousReviewerRestoresPersonalApproval() {
        Long id = startTwoSteps();
        flowLongEngine.executeTask(activeTasks(id).getFirst().getId(), user(2L, "乙"), null);
        flowLongEngine.executeRejectTask(activeTasks(id).getFirst(), null, user(3L, "丙"), null, false);
        login("2", true);
        var returned = activeTasks(id).getFirst();
        assertEquals(1, entries.resolve(id, KEY).tasks().size(), "驳回类型 " + returned.getTaskType());
    }

    @Test
    void orSignIncludesSecondActorAndExpiresAfterOtherActorCompletes() {
        Long id = start(3);
        login("3", true);
        Long task = activeTasks(id).getFirst().getId();
        assertEquals(task.toString(), entries.resolve(id, KEY).tasks().getFirst().taskId());
        assertTrue(entries.pendingInstanceIds("project:").contains(id));
        assertFalse(entries.pendingInstanceIds("contract:").contains(id));
        assertEquals(new WfApprovalEntryService.Summary(KEY, "SP-42", "复核", true),
                entries.summaries(List.of(id)).get(id));
        flowLongEngine.executeTask(task, user(2L, "乙"), null);
        assertTrue(entries.resolve(id, KEY).ended());
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        assertFalse(entries.pendingInstanceIds("project:").contains(id));
    }

    @Test
    void multipleTasksRemainDistinctAndGroupIdsCannotImpersonateUsers() {
        Long id = start(2);
        login("2", true);
        assertEquals(1, entries.resolve(id, KEY).tasks().size());
        jdbc.update("UPDATE flw_task_actor SET actor_id = '2' WHERE instance_id = ?", id);
        assertEquals(2, entries.resolve(id, KEY).tasks().size());
        jdbc.update("UPDATE flw_task_actor SET actor_type = ? WHERE instance_id = ?", ActorType.role.getValue(), id);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        assertFalse(entries.summaries(List.of(id)).get(id).pendingForMe());
    }

    @Test
    void suspendedInstanceCannotBeApprovedEvenWithActiveActors() {
        Long id = startTwoSteps();
        login("2", true);
        jdbc.update("UPDATE flw_his_instance SET instance_state = -2 WHERE id = ?", id);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        assertFalse(entries.pendingInstanceIds("project:").contains(id));
        assertFalse(entries.summaries(List.of(id)).get(id).pendingForMe());
    }

    @Test
    void protectsPermissionsBindingAndTenant() {
        Long id = start(3);
        assertThrows(BusinessException.class, () -> entries.resolve(id, KEY));
        login("1", true);
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        login("2", false);
        assertTrue(entries.resolve(id, KEY).missingTaskPermission());
        assertTrue(entries.resolve(id, KEY).tasks().isEmpty());
        assertTrue(entries.pendingInstanceIds("project:").isEmpty());
        login("2", true);
        assertThrows(BusinessException.class, () -> entries.resolve(id, "project:99"));
        when(bizViews.canOpenApprovalEntry(KEY, id)).thenReturn(false);
        assertThrows(BusinessException.class, () -> entries.resolve(id, KEY));
        when(bizViews.canOpenApprovalEntry(KEY, id)).thenReturn(true);
        TenantContextHolder.setTenantId(2L);
        assertThrows(BusinessException.class, () -> entries.resolve(id, KEY));
        assertTrue(entries.summaries(List.of(id)).isEmpty());
    }
}
