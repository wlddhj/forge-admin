package com.forge.modules.contract.service.bizview;

import com.forge.modules.contract.dto.ContractDtos;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.service.ContractService;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 合同审批入口只核对当前绑定，避免重提后误办旧任务或加载整份文档。 */
class ContractBizViewProviderTest {
    @Test
    void keepsContractNumberAsTextAndPreservesDocumentAccess() {
        ContractService service = mock(ContractService.class);
        var provider = new ContractBizViewProvider(service, mock(CtContractMapper.class));
        var contract = new ContractDtos.ContractResponse();
        contract.setContractNo("006666");
        contract.setProcessInstanceId(101L);
        when(service.getContract(42L)).thenReturn(contract);

        assertNull(provider.getBizView("42", 102L));
        var data = provider.getBizView("42", 101L);
        assertEquals(new WfBizViewField("合同编号", "006666"), data.getFields().getFirst());
        assertEquals(WfBizViewField.Format.TEXT, data.getFields().getFirst().getFormat());
        assertEquals(AttachmentBizTypes.CONTRACT, data.getAttachmentRef().getBizType());
        assertEquals(42L, data.getAttachmentRef().getBizId());
        assertTrue(data.isPreviewEnabled());
        assertEquals("/workflow/instance/101/biz-preview", data.getPreviewUrl());
    }

    @Test
    void previewTargetsOnlyTheContractsDesignatedArchive() {
        ContractService service = mock(ContractService.class);
        var provider = new ContractBizViewProvider(service, mock(CtContractMapper.class));
        var contract = new ContractDtos.ContractResponse();
        contract.setProcessInstanceId(101L);
        contract.setPdfAttachmentId(9007199254740993L);
        when(service.getContract(42L)).thenReturn(contract);

        assertNull(provider.getBizView("42", 102L));
        var data = provider.getBizView("42", 101L);
        assertEquals(5, data.getFields().size());
        assertEquals("/workflow/instance/101/biz-attachment/9007199254740993", data.getPreviewUrl());
    }

    @Test
    void resubmissionInvalidatesPreviousEntry() {
        CtContractMapper contracts = mock(CtContractMapper.class);
        ContractService service = mock(ContractService.class);
        var provider = new ContractBizViewProvider(service, contracts);
        CtContract contract = new CtContract();
        contract.setProcessInstanceId(101L);
        when(contracts.selectById(42L)).thenReturn(contract);
        try (var permissions = mockStatic(WorkflowPermissionSupport.class)) {
            assertFalse(provider.canOpenApprovalEntry("42", 101L));
            permissions.when(() -> WorkflowPermissionSupport.hasAuthority("contract:contract:list")).thenReturn(true);
            assertTrue(provider.canOpenApprovalEntry("42", 101L));
            contract.setProcessInstanceId(102L);
            assertFalse(provider.canOpenApprovalEntry("42", 101L));
            assertTrue(provider.canOpenApprovalEntry("42", 102L));
            verifyNoInteractions(service);
        }
    }
}
