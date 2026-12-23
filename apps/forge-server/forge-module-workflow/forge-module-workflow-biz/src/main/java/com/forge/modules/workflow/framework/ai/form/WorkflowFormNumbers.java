package com.forge.modules.workflow.framework.ai.form;

import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Suggestion;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields.Field;

import java.math.BigDecimal;
import java.util.Map;
import java.util.regex.Pattern;

/** 从申请原文核对完整数字和金额单位。只转换能精确表示的数值，人工修改仍由字段按目标单位校验。 */
final class WorkflowFormNumbers {
    private static final String SCALE = "(?:[十百千]?万|千|亿)";
    private static final Map<String, Integer> POWERS = Map.of(
            "千", 3, "万", 4, "十万", 5, "百万", 6, "千万", 7, "亿", 8);
    private static final Pattern MONEY = Pattern.compile(
            "金额|预算|总额|单价|总价|价款|费用|经费|成本|价格|报价|[（(]\\h*" + SCALE + "?元");
    private static final Pattern FIELD_UNIT = Pattern.compile("(" + SCALE + ")\\h*(?:元|[）)])");
    // 先找完整词，再比对模型摘录。否则 50 万元、50.5、1,250 中的数字前缀都可能被误当成原值。
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![0-9.+\\-十百千万亿])(?<!\\d[,eE])(-?\\d++(?:\\.\\d++)?)(?:\\h*(" + SCALE + "))?(?:\\h*(元))?");
    private static final Pattern CONTINUATION = Pattern.compile(
            "^(?:[.,]\\d|[eE][+\\-]?\\d|\\h*[0-9年月日十百千万亿%％‰]|\\h*(?:美元|欧元|港元|日元))");
    private static final Pattern COUNT_UNIT = Pattern.compile("^\\h*(?:台|件|套|支|份|个|人次|吨|米|平方米)");
    private static final String ALTERNATIVE = "\\s{0,4}[\\p{IsHan}]{0,3}?\\s{0,4}(?:或(?:者)?|至|到|[-—~～/])\\s{0,4}";
    private static final Pattern LEFT_NUMBER = Pattern.compile("\\d" + ALTERNATIVE + "$");
    private static final Pattern RIGHT_NUMBER = Pattern.compile("^" + ALTERNATIVE + "[+\\-]?\\d");

    private WorkflowFormNumbers() {}

    /** 允许模型漏摘倍率，展示时补齐原文。相同数字有不同单位、金额范围或转换越界时不提供建议。 */
    static Suggestion resolve(Field field, String text, String quote) {
        var tokens = TOKEN.matcher(text);
        Suggestion result = null;
        while (tokens.find()) {
            String digits = tokens.group(1);
            String scale = tokens.group(2);
            String full = tokens.group();
            if (!quote.equals(digits) && !quote.equals(full)
                    && !(scale != null && quote.equals(text.substring(tokens.start(), tokens.end(2))))) continue;
            if (CONTINUATION.matcher(text).region(tokens.end(), text.length()).find()
                    || LEFT_NUMBER.matcher(text).region(0, tokens.start()).find()
                    || RIGHT_NUMBER.matcher(text).region(tokens.end(), text.length()).find()) continue;

            String value = digits;
            String evidence = quote;
            if (scale != null || tokens.group(3) != null) {
                if (!MONEY.matcher(field.label()).find()) return null;
                if (scale != null && tokens.group(3) == null
                        && COUNT_UNIT.matcher(text).region(tokens.end(), text.length()).find()) return null;
                // 未标单位的金额默认按元填写。字段明确标为万元等单位时，只移动两端相差的小数位。
                var target = FIELD_UNIT.matcher(field.label());
                int shift = (scale == null ? 0 : POWERS.get(scale)) - (target.find() ? POWERS.get(target.group(1)) : 0);
                if (scale != null || shift != 0) evidence = full;
                if (shift != 0) {
                    value = new BigDecimal(digits).movePointRight(shift).stripTrailingZeros().toPlainString();
                }
            }
            // 必须对换算后的值执行表单上下限和精度校验，失败时绝不改用原始数字。
            if (field.parse(value) == null || result != null && !result.value().equals(value)) return null;
            result = new Suggestion(field, evidence, value);
        }
        return result;
    }
}
