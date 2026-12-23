package com.forge.modules.workflow.dto.bizview;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 业务单据只读字段。业务模块声明值的含义，页面和打印共用对应的展示规则。
 *
 * @author forge-admin
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
public class WfBizViewField {

    /** 只允许预定义的展示格式，旧版单据不传格式时按文本展示。 */
    public enum Format {
        /** 原样展示的文本，包括已翻译的字典标签。 */
        TEXT,
        /** 以元为单位的人民币金额，原值为十进制字符串。 */
        CNY,
        /** 日期时间，按系统时区转换为秒级时间戳字符串。 */
        DATETIME,
        /** 纯日期（yyyy-MM-dd）。 */
        DATE,
        /** 整数数量，保留零值。 */
        INTEGER
    }

    /** 保留已有提供方使用的双参数构造方法，数字样式的编号也按文本原样显示。 */
    public WfBizViewField(String label, String value) {
        this(label, value, Format.TEXT);
    }

    /** 与业务列表的时间戳序列化口径一致，未发生的时间保留为空。 */
    public static WfBizViewField dateTime(String label, LocalDateTime time) {
        String seconds = time == null ? null : String.valueOf(time.atZone(ZoneId.systemDefault()).toEpochSecond());
        return new WfBizViewField(label, seconds, Format.DATETIME);
    }

    /** 字段展示名（如「合同标题」） */
    private String label;

    /** 字段原值，空值由前端显示为占位符。 */
    private String value;

    /** 显示格式，不包含前端模板或脚本。 */
    private Format format = Format.TEXT;
}
