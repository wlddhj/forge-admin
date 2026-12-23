package com.forge.modules.workflow.framework.ai.review;

import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Item;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Calculation;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Finding;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Note;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 汇总本地检查和通过授权校验的追问。合并不调用模型，也不把本地证据追加到模型输入。 */
public record ReviewAdvice(List<Issue> findings, List<Note> questions, String opinion) {
    private static final Pattern DATE_ORDER = Pattern.compile(
            "早于|晚于|迟于|先于|倒置|颠倒|(?:日期|时间)的?(?:先后|顺序)|在.+之[前后]");
    private static final Pattern AMOUNT_MISMATCH = Pattern.compile(
            "差额|相差|差值|(?:合计|加总|之和|总和|明细|乘积|相乘|复算|计算|各项费用|单价乘以?数量)"
                    + ".*(?:不一致|不符|不等|差异|偏差|出入|不匹配|对不上)");
    private static final Pattern PUNCTUATION = Pattern.compile("[\\s\\p{P}]+");

    /** 已核对的本地问题。mergedQuestions 仅计同一问题的模型追问，slots 始终保留本地原始依据。 */
    public record Issue(String title, String text, List<Integer> slots, Calculation calculation, int mergedQuestions) {}

    private record QuestionKey(String text, Set<Integer> slots) {}

    /** 必须先校验整份模型输出。即使追问会被合并，也不能跳过对其内容和引用范围的检查。 */
    public static ReviewAdvice compose(List<Item> items, List<Note> verifiedQuestions) {
        var remaining = new ArrayList<>(verifiedQuestions);
        var issues = new ArrayList<Issue>();
        for (var finding : ReviewRules.inspect(items)) {
            int before = remaining.size();
            remaining.removeIf(question -> matches(finding, question, items));
            issues.add(new Issue(finding.title(), finding.text(), finding.slots(), finding.calculation(),
                    before - remaining.size()));
        }

        // 同一组依据仅消除标点、空格或引用顺序不同的重复提问。不同的澄清目的分别保留。
        var seen = new HashSet<QuestionKey>();
        var questions = remaining.stream().filter(q -> seen.add(new QuestionKey(
                PUNCTUATION.matcher(q.text()).replaceAll(""), Set.copyOf(q.slots())))).toList();
        // 每条意见独立成行，页面可逐条取舍。保留完整草稿，实际写入审批框时校验含手写内容的 500 字上限。
        String opinion = Stream.concat(issues.stream().map(Issue::text), questions.stream().map(Note::text))
                // 表单标题允许换行，不能把同一条建议拆成可单独采用的片段。
                .map(line -> line.replaceAll("\\R", " ")).distinct().collect(Collectors.joining("\n"));
        return new ReviewAdvice(List.copyOf(issues), questions, opinion);
    }

    private static boolean matches(Finding finding, Note question, List<Item> items) {
        var refs = question.slots();
        if (!finding.slots().containsAll(refs)) return false;
        return switch (finding.kind()) {
            // 同一对日期还可能有其他疑问，例如出差时长或节假日安排，不能仅凭字段去重。
            case PERIOD -> refs.size() == 2 && DATE_ORDER.matcher(question.text()).find();
            // 明细可能多于模型的引用上限。要求引用申报值并明确问到差额，避免吞掉某项费用的用途。
            case AMOUNT -> {
                int total = finding.slots().getFirst();
                // slot 为服务端从 1 顺序分配的本轮序号。剔除字段名本身的“合计”，避免把计税口径等独立疑点当作复算差额。
                String label = items.get(total - 1).material().label();
                yield refs.contains(total) && AMOUNT_MISMATCH.matcher(question.text().replace(label, "")).find();
            }
            // 缺失或无效项不能勾选，不可能成为已校验的模型引用。
            case REQUIRED, INVALID -> false;
        };
    }
}
