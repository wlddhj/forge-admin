package com.forge.modules.contract.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.contract.config.ContractProperties;
import com.forge.modules.contract.dto.ContractDtos;
import com.forge.modules.contract.entity.CtCategory;
import com.forge.modules.contract.entity.CtContract;
import com.forge.modules.contract.entity.CtTemplate;
import com.forge.modules.contract.entity.CtTemplateVersion;
import com.forge.modules.contract.framework.pdf.PdfRenderClient;
import com.forge.modules.contract.framework.pdf.WatermarkStamper;
import com.forge.modules.contract.listener.ContractModelProvisioner;
import com.forge.modules.contract.mapper.CtCategoryMapper;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.mapper.CtTemplateMapper;
import com.forge.modules.contract.mapper.CtTemplateVersionMapper;
import com.forge.modules.contract.service.ContractNoGenerator;
import com.forge.modules.system.dto.attachment.AttachmentResponse;
import com.forge.modules.system.service.SysAttachmentService;
import com.forge.modules.system.service.SysTenantService;
import com.forge.modules.workflow.service.WfProcessInstanceService;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 合同编号与定稿事务回归
 *
 * @author forge-admin
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContractManualNoTest {

    @Mock
    private CtContractMapper contractMapper;
    @Mock
    private CtTemplateMapper templateMapper;
    @Mock
    private CtCategoryMapper categoryMapper;
    @Mock
    private CtTemplateVersionMapper versionMapper;
    @Mock
    private PdfRenderClient pdfRenderClient;
    @Mock
    private WatermarkStamper watermarkStamper;
    @Mock
    private ContractNoGenerator contractNoGenerator;
    @Mock
    private SysAttachmentService attachmentService;
    @Mock
    private SysTenantService tenantService;
    @Mock
    private WfProcessInstanceService processInstanceService;
    @Mock
    private ContractModelProvisioner modelProvisioner;

    @Mock
    private com.forge.modules.contract.service.ContractCategoryService categoryService;

    @Mock
    private PlatformTransactionManager transactionManager;

    private ContractServiceImpl build() {
        return new ContractServiceImpl(contractMapper, templateMapper, categoryMapper,
                categoryService, versionMapper, pdfRenderClient, watermarkStamper, contractNoGenerator,
                attachmentService, tenantService, processInstanceService, modelProvisioner,
                new ContractProperties(), new ObjectMapper(), transactionManager);
    }

    private ContractDtos.CreateRequest request(String no) {
        ContractDtos.CreateRequest r = new ContractDtos.CreateRequest();
        r.setTemplateId(1L);
        r.setTitle("测试合同");
        r.setContractNo(no);
        return r;
    }

    private CtTemplate enabledTemplate() {
        CtTemplate t = new CtTemplate();
        t.setId(1L);
        t.setStatus(CtTemplate.STATUS_ENABLED);
        t.setCurrentVersionId(9L);
        return t;
    }

    @Test
    void createRejectsDuplicateManualNo() {
        lenient().when(templateMapper.selectById(1L)).thenReturn(enabledTemplate());
        when(contractMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> build().createContract(request("CT-LD-20261116-0001")));
        assertTrue(ex.getMessage().contains("已存在"));
    }

    @Test
    void createAllowsBlankNo() {
        lenient().when(templateMapper.selectById(1L)).thenReturn(enabledTemplate());
        lenient().when(contractMapper.selectCount(any())).thenReturn(0L);
        lenient().when(contractMapper.insert(any(com.forge.modules.contract.entity.CtContract.class))).thenReturn(1);

        // 留空不查重、不落编号，不抛异常即过
        build().createContract(request(" "));
    }

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), CtContract.class);
    }

    @Test
    void archiveDoesNotUploadWhenClaimFails() {
        prepareArchive();
        when(contractMapper.update(isNull(), any())).thenReturn(0);
        build().finalizeApproved(approvingContract());
        verifyNoInteractions(attachmentService);
    }

    @Test
    void missingCategoryFailsBeforeRenderingOrUploading() {
        prepareArchive();
        when(categoryMapper.selectById(4L)).thenReturn(null);
        assertThrows(BusinessException.class, () -> build().finalizeApproved(approvingContract()));
        verifyNoInteractions(pdfRenderClient, attachmentService, transactionManager);
    }

    @Test
    void archiveLinkFailureRollsBackClaim() {
        TransactionStatus tx = prepareArchive();
        when(contractMapper.update(isNull(), any())).thenReturn(1, 0);
        AttachmentResponse attachment = new AttachmentResponse();
        attachment.setId(5L);
        when(attachmentService.upload(any(InputStream.class), eq(1L), eq("application/pdf"),
                eq("contract-2.pdf"), eq("contract"), eq(2L))).thenReturn(attachment);

        assertThrows(BusinessException.class, () -> build().finalizeApproved(approvingContract()));
        var order = inOrder(contractMapper, attachmentService, transactionManager);
        order.verify(contractMapper).update(isNull(), any());
        order.verify(attachmentService).upload(any(InputStream.class), eq(1L), eq("application/pdf"),
                eq("contract-2.pdf"), eq("contract"), eq(2L));
        order.verify(contractMapper).update(isNull(), any());
        order.verify(transactionManager).rollback(tx);
    }

    private TransactionStatus prepareArchive() {
        CtTemplate template = enabledTemplate();
        template.setCategoryId(4L);
        when(templateMapper.selectById(1L)).thenReturn(template);
        CtTemplateVersion version = new CtTemplateVersion();
        version.setContentHtml("<p>合同</p>");
        when(versionMapper.selectById(9L)).thenReturn(version);
        when(categoryMapper.selectById(4L)).thenReturn(new CtCategory());
        when(pdfRenderClient.render(any(), any(), any(), any(), any(), any())).thenReturn(new byte[]{1});
        when(watermarkStamper.stamp(any(), any())).thenReturn(new byte[]{2});
        TransactionStatus tx = mock(TransactionStatus.class);
        when(transactionManager.getTransaction(any())).thenReturn(tx);
        return tx;
    }

    private CtContract approvingContract() {
        CtContract contract = new CtContract();
        contract.setId(2L);
        contract.setStatus(CtContract.STATUS_APPROVING);
        contract.setTemplateId(1L);
        contract.setTemplateVersionId(9L);
        contract.setProcessInstanceId(3L);
        contract.setContractNo("TEST");
        return contract;
    }
}
