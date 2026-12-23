package com.forge.modules.workflow.framework.ai.review;

import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Item;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 只对有明确含义的字段复算，所有提示均保留可回查的原字段。 */
public final class ReviewRules {
    private static final List<List<String>> PERIODS = List.of(List.of("开始日期", "结束日期"),
            List.of("开始时间", "结束时间"), List.of("出发日期", "返回日期"), List.of("起始日期", "截止日期"),
            List.of("立项日期", "开标时间"));
    private static final Set<String> TOTALS = Set.of("报销总金额", "报销金额", "报销总额", "总金额", "合计金额", "费用合计",
            "费用总额", "报销合计", "报销费用合计", "合计", "总价");

    private ReviewRules() {}

    /** 文案仅提示复核，slots 对应本次材料，不使用业务主键。 */
    public record Note(String text, List<Integer> slots) {}

    /** 缺失项和格式问题分别提示，缺失或含糊的数据不参与跨字段运算。 */
    public static List<Note> inspect(List<Item> items) {
        var result = new ArrayList<Note>();
        var byLabel = new LinkedHashMap<String, List<Item>>();
        for (var item : items) {
            var field = item.material();
            if (item.missing()) result.add(new Note("请补充必填项「" + field.label() + "」。", List.of(field.slot())));
            if (item.invalid()) result.add(new Note("请核对「" + field.label() + "」的格式或取值。", List.of(field.slot())));
            byLabel.computeIfAbsent(field.label(), ignored -> new ArrayList<>()).add(item);
        }
        // 带前缀的起止日期仅在相同事项内配对，例如出差开始日期和出差结束日期。
        for (String label : byLabel.keySet()) {
            var start = unique(byLabel, label);
            if (start == null || start.day() == null) continue;
            for (var pair : PERIODS) {
                if (!label.endsWith(pair.getFirst())) continue;
                String endLabel = label.substring(0, label.length() - pair.getFirst().length()) + pair.getLast();
                var end = unique(byLabel, endLabel);
                if (end != null && end.day() != null && start.day().isAfter(end.day())) {
                    result.add(new Note("「" + label + "」晚于「" + endLabel + "」，请核对日期。",
                            slots(List.of(start, end))));
                }
            }
        }
        compareAmounts(items, result);
        return List.copyOf(result);
    }

    private static Item unique(Map<String, List<Item>> fields, String label) {
        var entries = fields.get(label);
        return entries != null && entries.size() == 1 ? entries.getFirst() : null;
    }

    // 金额统一使用十进制。只比较同一标注单位，跳过多合计、同名明细和不完整明细。
    private static void compareAmounts(List<Item> items, List<Note> result) {
        var totals = items.stream().filter(i -> TOTALS.contains(name(i))).toList();
        if (totals.size() != 1 || totals.getFirst().number() == null) return;
        Item total = totals.getFirst();
        var fees = items.stream().filter(i -> {
            String label = i.material().label().replaceFirst("[（(][^（）()]*[）)]$", "");
            return label.endsWith("费") || label.endsWith("费用");
        }).toList();
        if (!fees.isEmpty()) {
            if (fees.size() < 2 || fees.stream().anyMatch(i -> !name(i).endsWith("费") && !name(i).endsWith("费用"))
                    || fees.stream().map(ReviewRules::name).distinct().count() != fees.size()
                    || fees.stream().anyMatch(i -> i.number() == null || !unit(i).equals(unit(total)))) return;
            compare(total, fees, "费用明细合计", fees.stream().map(Item::number).reduce(BigDecimal.ZERO, BigDecimal::add),
                    result);
            return;
        }
        var prices = items.stream().filter(i -> "单价".equals(name(i))).toList();
        var counts = items.stream().filter(i -> "数量".equals(i.material().label())).toList();
        if (prices.size() == 1 && counts.size() == 1 && unit(prices.getFirst()).equals(unit(total))
                && prices.getFirst().number() != null && counts.getFirst().number() != null) {
            compare(total, List.of(prices.getFirst(), counts.getFirst()), "单价 × 数量",
                    prices.getFirst().number().multiply(counts.getFirst().number()), result);
        }
    }

    private static String name(Item item) {
        return item.material().label().replaceFirst("[（(]万?元[）)]$", "");
    }

    private static String unit(Item item) {
        String label = item.material().label();
        if (label.equals(name(item))) return "";
        return label.contains("万元") ? "万元" : "元";
    }

    private static void compare(Item total, List<Item> details, String title, BigDecimal amount, List<Note> result) {
        var difference = total.number().subtract(amount).abs();
        if (difference.signum() == 0) return;
        String suffix = unit(total);
        String text = title + "为 " + amount.stripTrailingZeros().toPlainString() + suffix + "，与「"
                + total.material().label() + "」相差 " + difference.stripTrailingZeros().toPlainString() + suffix
                + "，请核对差额。";
        result.add(new Note(text, slots(Stream.concat(Stream.of(total), details.stream()).toList())));
    }

    private static List<Integer> slots(List<Item> items) {
        return items.stream().map(i -> i.material().slot()).toList();
    }
}
