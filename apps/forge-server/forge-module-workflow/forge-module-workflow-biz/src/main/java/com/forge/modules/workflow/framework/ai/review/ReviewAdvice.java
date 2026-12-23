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
    private static final Pattern AMOUNT_BASIS = Pattern.compile(
            "合计|加总|之和|总和|明细|各项费用|乘积|相乘|乘以|单价乘数量|复算|计算结果");
    private static final Pattern AMOUNT_MISMATCH = Pattern.compile(
            "差额|相差|差值|不一致|不符|不等|差异|偏差|出入|不匹配|对不上|[高低大小多少]于|高出|超出|超过");
    private static final Pattern OTHER_ASPECT = Pattern.compile(
            "口径|税|币种|货币|汇率|单位|用途|归属|范围|分摊|凭证|发票");
    private static final Pattern ADDITIONAL_QUESTION = Pattern.compile(
            "另外|同时|并且|以及|并(?:请|说明|解释|核对|确认|补充)|[，,；;？?].*请");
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
        // 一句追问可能还要求核对另一件事，无法无损拆分时保留整句。
        if (!finding.slots().containsAll(refs) || ADDITIONAL_QUESTION.matcher(question.text()).find()) return false;
        return switch (finding.kind()) {
            // 同一对日期还可能有其他疑问，例如出差时长或节假日安排，不能仅凭字段去重。
            case PERIOD -> refs.size() == 2 && DATE_ORDER.matcher(question.text()).find();
            // 明细可能多于模型的引用上限。允许省略部分引用，但不能把总额与单项的差额当成整组复算。
            case AMOUNT -> {
                int total = finding.slots().getFirst();
                if (!refs.contains(total)) yield false;
                // 去掉申报字段名自带的“合计”。比较方向可在运算依据之前或之后，计税、币种等疑问独立保留。
                String label = items.get(total - 1).material().label();
                String text = question.text().replace(label, "");
                yield AMOUNT_BASIS.matcher(text).find() && AMOUNT_MISMATCH.matcher(text).find()
                        && !OTHER_ASPECT.matcher(text).find();
            }
            // 缺失或无效项不能勾选，不可能成为已校验的模型引用。
            case REQUIRED, INVALID -> false;
        };
    }
}
