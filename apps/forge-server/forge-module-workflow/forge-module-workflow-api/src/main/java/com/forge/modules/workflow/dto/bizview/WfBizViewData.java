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

    /** 预览详情在基本字段之后展示的可选分组，不加入审批摘要和打印。 */
    @Singular("detailSection")
    private List<WfBizViewSection> detailSections;

    /** 附件引用（可空；workflow 侧据此查询 sys_attachment 附件清单并代理下载） */
    private WfBizViewAttachmentRef attachmentRef;

    /** 仅表示 getBizPreview 能生成正文字节流，不影响详情和附件预览。 */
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
