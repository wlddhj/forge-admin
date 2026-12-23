package com.forge.modules.contract.service.bizview;

import com.forge.modules.contract.dto.ContractDtos;
import com.forge.modules.contract.dto.FieldDef;
import com.forge.modules.contract.mapper.CtContractMapper;
import com.forge.modules.contract.service.ContractService;
import com.forge.modules.system.constant.AttachmentBizTypes;
import com.forge.modules.system.util.DictLabelUtils;
import com.forge.modules.workflow.dto.bizview.WfBizViewAttachmentRef;
import com.forge.modules.workflow.dto.bizview.WfBizViewData;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.dto.bizview.WfBizViewSection;
import com.forge.modules.workflow.framework.WorkflowPermissionSupport;
import com.forge.modules.workflow.spi.WfBizViewProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 合同业务单据视图提供方（businessKey 前缀 contract:）。
 * <p>
 * 审批摘要展示管理字段。详情补充合同绑定版本的模板变量，归档附件与实时水印 PDF 分别读取。
 *
 * @author forge-admin
 */
@Component
@RequiredArgsConstructor
public class ContractBizViewProvider implements WfBizViewProvider {

    /** businessKey 前缀（对齐 ContractServiceImpl.BUSINESS_KEY_PREFIX 的冒号前段） */
    public static final String BIZ_TYPE = "contract";

    /** 合同状态字典类型（码值对齐 ct_contract.status，种子见 upgrade-20261118-contract-status-dict.sql） */
    public static final String STATUS_DICT_TYPE = "contract_status";

    private final ContractService contractService;
    private final CtContractMapper contractMapper;

    @Override
    public String bizType() {
        return BIZ_TYPE;
    }

    @Override
    public boolean canOpenApprovalEntry(String bizId, Long instanceId) {
        Long id = parseBizId(bizId);
        if (id == null || !WorkflowPermissionSupport.hasAuthority("contract:contract:list")) {
            return false;
        }
        // 重新提交会替换实例，按单据当前绑定校验，不加载模板、附件或渲染 PDF。
        var contract = contractMapper.selectById(id);
        return contract != null && Objects.equals(instanceId, contract.getProcessInstanceId());
    }

    @Override
    public WfBizViewData getBizView(String bizId, Long instanceId) {
        Long id = parseBizId(bizId);
        if (id == null) {
            return null;
        }
        ContractDtos.ContractResponse contract = contractService.getContract(id);
        if (contract == null || !Objects.equals(instanceId, contract.getProcessInstanceId())) {
            return null;
        }

        var view = WfBizViewData.builder()
                .title(contract.getTitle())
                .text("合同编号", contract.getContractNo())
                .text("所属分类", contract.getCategoryName())
                .text("合同模板", contract.getTemplateName())
                .text("合同状态", statusName(contract.getStatus()))
                .text("备注", contract.getRemark())
                .attachmentRef(new WfBizViewAttachmentRef(AttachmentBizTypes.CONTRACT, id))
                .previewEnabled(true);
        List<WfBizViewField> fields = templateFields(contract);
        if (!fields.isEmpty()) {
            view.detailSection(new WfBizViewSection("模板与变量", fields));
        }
        return view.build();
    }

    /** 只按绑定模板声明的字段和顺序取值，避免把历史残留键、内部参数或嵌套对象带入工作流。 */
    private List<WfBizViewField> templateFields(ContractDtos.ContractResponse contract) {
        List<WfBizViewField> fields = new ArrayList<>();
        if (contract.getTemplateVersionNo() != null) {
            fields.add(new WfBizViewField("模板版本", "v" + contract.getTemplateVersionNo()));
        }
        if (contract.getFieldDefs() == null) {
            return fields;
        }
        for (FieldDef def : contract.getFieldDefs()) {
            if (def == null || def.getKey() == null || def.getKey().isBlank() || def.getKey().startsWith("__")
                    || def.getLabel() == null || def.getLabel().isBlank()) {
                continue;
            }
            Object value = contract.getFieldValues() == null ? null : contract.getFieldValues().get(def.getKey());
            if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) {
                fields.add(new WfBizViewField(def.getLabel(), Objects.toString(value, null)));
            }
        }
        return fields;
    }

    @Override
    public byte[] getBizPreview(String bizId, Long instanceId) {
        Long id = parseBizId(bizId);
        if (id == null) {
            return null;
        }
        ContractDtos.ContractResponse contract = contractService.getContract(id);
        return contract != null && Objects.equals(instanceId, contract.getProcessInstanceId())
                ? contractService.previewPdf(id) : null;
    }

    private Long parseBizId(String bizId) {
        try {
            return Long.parseLong(bizId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 合同状态 label：统一走通用字典转换工具（contract_status 字典），
     * 未命中（字典未配置/码值越界）回退码值本身，不在业务侧硬编码映射
     */
    private String statusName(Integer status) {
        if (status == null) {
            return null;
        }
        return DictLabelUtils.resolveOrDefault(STATUS_DICT_TYPE, status, String.valueOf(status));
    }
}
