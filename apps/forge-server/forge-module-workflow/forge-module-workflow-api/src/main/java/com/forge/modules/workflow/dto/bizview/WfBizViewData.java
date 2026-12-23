package com.forge.modules.workflow.dto.bizview;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.Singular;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 业务模块提供审批摘要、附件引用和独立的预览入口。详情及子表由业务模块自己加载。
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

    /** 业务模块指定的只读预览地址。详情使用注册的站内路由，PDF 使用当前实例的文件代理。 */
    private String previewUrl;

    /** 附件引用（可空；workflow 侧据此查询 sys_attachment 附件清单并代理下载） */
    private WfBizViewAttachmentRef attachmentRef;

    /** 兼容已有 PDF 提供方，未指定地址时使用实例的 biz-preview 接口。 */
    private boolean previewEnabled;

    /** 按业务含义组装字段，附件和预览继续使用同一份单据定义。 */
    public static class WfBizViewDataBuilder {

        /** 指向合同等单据指定的归档 PDF，尚未归档时由当前实例的预览接口生成 PDF。 */
        public WfBizViewDataBuilder pdfPreview(Long instanceId, Long attachmentId) {
            String path = attachmentId == null ? "/biz-preview" : "/biz-attachment/" + attachmentId;
            return previewEnabled(true).previewUrl("/workflow/instance/" + instanceId + path);
        }

        /** 添加文本字段，允许空值。 */
        public WfBizViewDataBuilder text(String label, String value) {
            return field(new WfBizViewField(label, value));
        }

        /** 添加人民币金额（元）。保留十进制原值，避免提前拼接货币符号或损失精度。 */
        public WfBizViewDataBuilder cny(String label, BigDecimal yuan) {
            return field(new WfBizViewField(label, yuan == null ? null : yuan.toPlainString(), WfBizViewField.Format.CNY));
        }

        /** 添加纯日期，按日历日传输，避免时区换算。 */
        public WfBizViewDataBuilder date(String label, LocalDate date) {
            return field(new WfBizViewField(label, date == null ? null : date.toString(), WfBizViewField.Format.DATE));
        }

        /** 添加含日期的时间，沿用列表接口的秒级时间戳。 */
        public WfBizViewDataBuilder dateTime(String label, LocalDateTime dateTime) {
            return field(WfBizViewField.dateTime(label, dateTime));
        }

        /** 添加整数，空值和零值分别传输。 */
        public WfBizViewDataBuilder integer(String label, Integer number) {
            return field(new WfBizViewField(label, number == null ? null : number.toString(), WfBizViewField.Format.INTEGER));
        }
    }
}
