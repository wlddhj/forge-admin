package com.forge.modules.workflow.dto.bizview;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.Singular;

import java.math.BigDecimal;
import java.util.List;

/**
 * 业务单据只读视图数据（业务模块经 {@code WfBizViewProvider} 提供，
 * 审批抽屉/流程详情以通用 descriptions 渲染）
 *
 * @author forge-admin
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class WfBizViewData {

    /** 单据标题（可空，缺省时前端回退实例标题） */
    private String title;

    /** 显式选择可见字段，按声明顺序展示。 */
    @Singular("field")
    private List<WfBizViewField> fields;

    /** 附件引用（可空；workflow 侧据此查询 sys_attachment 附件清单并代理下载） */
    private WfBizViewAttachmentRef attachmentRef;

    /** 是否支持单据预览（getBizPreview 返回字节流，如合同 PDF） */
    private boolean previewEnabled;

    /** 按业务含义组装字段，附件和预览继续使用同一份单据定义。 */
    public static class WfBizViewDataBuilder {

        /** 添加文本字段，允许空值。 */
        public WfBizViewDataBuilder text(String label, String value) {
            return field(new WfBizViewField(label, value));
        }

        /** 添加人民币金额（元）。保留十进制原值，避免提前拼接货币符号或损失精度。 */
        public WfBizViewDataBuilder cny(String label, BigDecimal yuan) {
            return field(new WfBizViewField(label, yuan == null ? null : yuan.toPlainString(), WfBizViewField.Format.CNY));
        }
    }
}
