package com.forge.modules.demo.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.common.exception.BusinessException;
import com.forge.framework.security.utils.SecurityHelper;
import com.forge.modules.demo.config.ProjectWorkflowProperties;
import com.forge.modules.demo.dto.ProjectSubmitRequest;
import com.forge.modules.demo.entity.BizProject;
import com.forge.modules.demo.mapper.BizProjectMapper;
import com.forge.modules.system.service.SysDictDataService;
import com.forge.modules.system.util.DictLabelUtils;
import com.forge.modules.workflow.dto.instance.ProcessInstanceResponse;
import com.forge.modules.workflow.dto.instance.ProcessStartRequest;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.service.WfApprovalEntryService;
import com.forge.modules.workflow.service.WfProcessDefinitionService;
import com.forge.modules.workflow.service.WfProcessInstanceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 项目立项服务对接规则单测
 */
class ProjectApprovalServiceImplTest {

    private final BizProjectMapper projectMapper = mock(BizProjectMapper.class);
    private final WfProcessDefinitionService definitionService = mock(WfProcessDefinitionService.class);
    private final WfProcessInstanceService instanceService = mock(WfProcessInstanceService.class);
    private final ProjectWorkflowProperties properties = new ProjectWorkflowProperties();
    private final WfApprovalEntryService approvalEntries = mock(WfApprovalEntryService.class);

    private final ProjectApprovalServiceImpl service =
            new ProjectApprovalServiceImpl(projectMapper, definitionService, instanceService, properties, approvalEntries);

    @BeforeEach
    void setUpDictLabel() {
        // 静态字典工具初始化：mock 服务默认返回空列表 → resolveMap 空映射（未命中回退码值本身），
        // 并清空上一用例可能残留的静态缓存
        DictLabelUtils.init(mock(SysDictDataService.class));
        DictLabelUtils.evictLocalCache();
    }

    private ProjectSubmitRequest request() {
        ProjectSubmitRequest request = new ProjectSubmitRequest();
        request.setProjectName("智慧园区一期");
        request.setTotalAmount(new BigDecimal("12000.50"));
        request.setBizUser("张三");
        request.setDeptName("研发部");
        request.setRemark("首期立项");
        return request;
    }

    private ProcessInstanceResponse instance(String id, boolean active) {
        ProcessInstanceResponse response = new ProcessInstanceResponse();
        response.setId(id);
        response.setProcessNo("PRJ-" + id);
        response.setEndTime(active ? null : java.time.LocalDateTime.of(2026, 1, 1, 0, 0));
        return response;
    }

    @Test
    @DisplayName("提交：落库+按key解析定义+发起流程+回写新实例")
    void submit_startsProcessAndWritesBackInstanceId() {
        doAnswer(inv -> {
            ((BizProject) inv.getArgument(0)).setId(10L);
            return 1;
        }).when(projectMapper).insert(any(BizProject.class));
        when(definitionService.getLatestDefinitionIdByKey("project_approval")).thenReturn("123");
        when(instanceService.startProcess(any(ProcessStartRequest.class))).thenReturn(instance("789", true));

        ProjectSubmitRequest input = request();
        input.setProjectDate(LocalDate.of(2028, 2, 29));
        input.setBidOpeningTime(LocalDateTime.of(2028, 3, 15, 9, 30, 45));
        input.setBidderCount(0);
        Long id = service.submitProject(input);

        assertEquals(10L, id);
        var inserted = ArgumentCaptor.forClass(BizProject.class);
        verify(projectMapper).insert(inserted.capture());
        assertEquals(input.getProjectDate(), inserted.getValue().getProjectDate());
        assertEquals(input.getBidOpeningTime(), inserted.getValue().getBidOpeningTime());
        assertEquals(0, inserted.getValue().getBidderCount());
        ArgumentCaptor<ProcessStartRequest> captor = ArgumentCaptor.forClass(ProcessStartRequest.class);
        verify(instanceService).startProcess(captor.capture());
        ProcessStartRequest start = captor.getValue();
        assertEquals("123", start.getProcessDefinitionId());
        assertEquals("project:10", start.getBusinessKey());
        assertEquals("智慧园区一期", start.getVariables().get("projectName"));
        assertEquals(new BigDecimal("12000.50"), start.getVariables().get("totalAmount"));
        assertEquals("2028-02-29", start.getVariables().get("projectDate"));
        assertEquals(input.getBidOpeningTime().atZone(ZoneId.systemDefault()).toEpochSecond(),
                start.getVariables().get("bidOpeningTime"));
        assertEquals(0, start.getVariables().get("bidderCount"));
        assertEquals("张三", start.getVariables().get("bizUser"));

        ArgumentCaptor<BizProject> updateCaptor = ArgumentCaptor.forClass(BizProject.class);
        verify(projectMapper).updateById(updateCaptor.capture());
        assertEquals(10L, updateCaptor.getValue().getId());
        assertEquals(789L, updateCaptor.getValue().getProcessInstanceId());
        assertEquals("PRJ-789", updateCaptor.getValue().getProcessNo());
    }

    @Test
    @DisplayName("提交：发起失败 → 500（事务回滚业务记录）")
    void submit_failsWhenNoActiveInstance() {
        doAnswer(inv -> {
            ((BizProject) inv.getArgument(0)).setId(11L);
            return 1;
        }).when(projectMapper).insert(any(BizProject.class));
        when(definitionService.getLatestDefinitionIdByKey(anyString())).thenReturn("123");
        when(instanceService.startProcess(any(ProcessStartRequest.class)))
                .thenThrow(new BusinessException(500, "流程发起失败"));

        BusinessException e = assertThrows(BusinessException.class, () -> service.submitProject(request()));
        assertEquals(500, e.getCode());
    }

    @Test
    @DisplayName("预览复用立项详情，即使是发起人也不授予操作入口")
    void previewUsesProjectDetailWithNoActions() {
        BizProject project = new BizProject();
        project.setId(42L);
        project.setProjectName("智慧园区一期");
        project.setProcessInstanceId(101L);
        project.setCreateBy(1L);
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        when(projectMapper.selectById(42L)).thenReturn(project);
        var flow = instance("101", true);
        flow.setBusinessKey("project:42");
        when(instanceService.getInstanceById("101")).thenReturn(flow);
        try (MockedStatic<SecurityHelper> security = mockStatic(SecurityHelper.class)) {
            security.when(SecurityHelper::getCurrentUserId).thenReturn(1L);
            var detail = service.getProjectPreview(42L, 101L);
            assertEquals("智慧园区一期", detail.getProjectName());
            assertFalse(detail.getCancelable());
            assertTrue(service.getProject(42L).getCancelable());
        }
    }

    @Test
    @DisplayName("预览拒绝不同业务、不同立项、已被重提替换和不存在的绑定")
    void previewRejectsUnrelatedOrStaleBindings() {
        var flow = instance("101", false);
        when(instanceService.getInstanceById("101")).thenReturn(flow);
        for (String key : List.of("contract:42", "project:43")) {
            flow.setBusinessKey(key);
            assertEquals(404, assertThrows(BusinessException.class,
                    () -> service.getProjectPreview(42L, 101L)).getCode());
        }
        verify(projectMapper, never()).selectById(42L);
        flow.setBusinessKey("project:42");
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.getProjectPreview(42L, 101L)).getCode());
        BizProject project = new BizProject();
        project.setProcessInstanceId(102L);
        when(projectMapper.selectById(42L)).thenReturn(project);
        assertEquals(404, assertThrows(BusinessException.class,
                () -> service.getProjectPreview(42L, 101L)).getCode());
    }

    @Test
    @DisplayName("撤销：发起人本人+审批中 → 委托平台撤销实例")
    void cancel_delegatesToInstanceService() {
        BizProject project = new BizProject();
        project.setId(5L);
        project.setCreateBy(1L);
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        project.setProcessInstanceId(99L);
        when(projectMapper.selectById(5L)).thenReturn(project);

        try (MockedStatic<SecurityHelper> security = mockStatic(SecurityHelper.class)) {
            security.when(SecurityHelper::getCurrentUserId).thenReturn(1L);
            service.cancelProject(5L);
        }
        verify(instanceService).cancelProcess("99");
    }

    @Test
    @DisplayName("撤销：非发起人 → 403 拒绝")
    void cancel_rejectsNonOwner() {
        BizProject project = new BizProject();
        project.setId(5L);
        project.setCreateBy(1L);
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        project.setProcessInstanceId(99L);
        when(projectMapper.selectById(5L)).thenReturn(project);

        try (MockedStatic<SecurityHelper> security = mockStatic(SecurityHelper.class)) {
            security.when(SecurityHelper::getCurrentUserId).thenReturn(2L);
            BusinessException e = assertThrows(BusinessException.class, () -> service.cancelProject(5L));
            assertEquals(403, e.getCode());
        }
        verify(instanceService, never()).cancelProcess(anyString());
    }

    @Test
    @DisplayName("撤销：非审批中 → 400 拒绝")
    void cancel_rejectsTerminalStatus() {
        BizProject project = new BizProject();
        project.setId(5L);
        project.setCreateBy(1L);
        project.setApproveStatus(BizProject.STATUS_APPROVED);
        when(projectMapper.selectById(5L)).thenReturn(project);

        BusinessException e = assertThrows(BusinessException.class, () -> service.cancelProject(5L));
        assertEquals(400, e.getCode());
    }

    @Test
    @DisplayName("当页实例一次批量查询，仅为绑定一致的记录补显编号、当前节点及待办")
    void pageBatchesOnlyMatchingSummaries() {
        BizProject project = new BizProject();
        project.setId(42L);
        project.setProjectDate(LocalDate.of(2028, 2, 29));
        project.setBidOpeningTime(LocalDateTime.of(2028, 3, 15, 9, 30, 45));
        project.setBidderCount(12);
        project.setCreateBy(1L);
        project.setProcessInstanceId(91L);
        project.setApproveStatus(BizProject.STATUS_APPROVING);
        BizProject other = new BizProject();
        other.setId(43L);
        other.setProcessInstanceId(92L);
        other.setProcessNo("保留已有编号");
        other.setApproveStatus(BizProject.STATUS_APPROVING);
        Page<BizProject> page = new Page<>(2, 2, 4);
        page.setRecords(List.of(project, other));
        when(projectMapper.selectPage(any(), any())).thenReturn(page);
        when(approvalEntries.summaries(List.of(91L, 92L))).thenReturn(Map.of(
                91L, new WfApprovalEntryService.Summary("project:42", "SP-42", "初审", true),
                92L, new WfApprovalEntryService.Summary("project:44", "SP-44", "财务", true)));
        try (var permissions = mockStatic(WorkflowPermissionSupport.class);
             var security = mockStatic(SecurityHelper.class)) {
            permissions.when(() -> WorkflowPermissionSupport.hasAuthority(anyString())).thenReturn(true);
            security.when(SecurityHelper::getCurrentUserId).thenReturn(1L);
            var result = service.pageProjects(2, 2, null, null, false);
            assertEquals(4, result.getTotal());
            assertEquals(2, result.getCurrent());
            var first = result.getRecords().getFirst();
            assertEquals(project.getProjectDate(), first.getProjectDate());
            assertEquals(project.getBidOpeningTime(), first.getBidOpeningTime());
            assertEquals(12, first.getBidderCount());
            assertEquals("SP-42", first.getProcessNo());
            assertEquals("初审", first.getCurrentNodeName());
            assertEquals(true, first.isPendingForMe());
            assertEquals(true, first.getCancelable());
            var second = result.getRecords().getLast();
            assertEquals("保留已有编号", second.getProcessNo());
            assertEquals(false, second.isPendingForMe());
            assertEquals(false, second.getCancelable());
        }
        verify(approvalEntries).summaries(List.of(91L, 92L));
    }

    @Test
    @DisplayName("待我审批范围为空时不发起无条件分页")
    void noPendingTasksCannotFallBackToAll() {
        try (var permissions = mockStatic(WorkflowPermissionSupport.class)) {
            permissions.when(() -> WorkflowPermissionSupport.hasAuthority(anyString())).thenReturn(true);
            var page = service.pageProjects(1, 20, null, null, true);
            assertEquals(0, page.getTotal());
            verify(approvalEntries).pendingInstanceIds("project:");
            verify(projectMapper, never()).selectPage(any(), any());
        }
    }

    @Test
    @DisplayName("详情：不存在 → 404")
    void getProject_notFound() {
        when(projectMapper.selectById(404L)).thenReturn(null);
        BusinessException e = assertThrows(BusinessException.class, () -> service.getProject(404L));
        assertEquals(404, e.getCode());
    }
}
