package com.forge.modules.workflow.framework.ai.review;

import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.entity.WfForm;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields;
import com.forge.modules.workflow.framework.ai.review.ReviewMaterials.Material;
import com.forge.modules.workflow.framework.ai.review.ReviewRules.Note;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Analysis;
import com.forge.modules.workflow.framework.ai.review.WorkflowFormReviewAgent.Facts;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 审核依据来自后端定义和实际取值，避免对未提供或不确定的数据给出结论。 */
class WorkflowReviewTest {
    private WfForm form(String fields) {
        var form = new WfForm();
        form.setFields(fields);
        return form;
    }

    @Test
    void expensesAndDatesKeepTheirOriginalEvidence() {
        var rule = form("""
                [{"field":"sum","type":"input","title":"报销总金额","props":{"type":"number"}},
                 {"field":"train","type":"inputNumber","title":"交通费"},
                 {"field":"hotel","type":"inputNumber","title":"住宿费"},
                 {"field":"meal","type":"inputNumber","title":"餐饮费"},
                 {"field":"start","type":"datePicker","title":"出差开始日期"},
                 {"field":"end","type":"datePicker","title":"出差结束日期"}]
                """);
        var result = ReviewRules.inspect(ReviewMaterials.fromForm(rule, """
                {"sum":3800,"train":1200,"hotel":1600,"meal":500,"start":"2026-08-31","end":"2026-08-01"}
                """));
        assertEquals(2, result.size());
        assertEquals(List.of(5, 6), result.getFirst().slots());
        assertEquals(List.of(1, 2, 3, 4), result.getLast().slots());
        assertTrue(result.getLast().text().contains("3300") && result.getLast().text().contains("500"));
        assertTrue(ReviewRules.inspect(ReviewMaterials.fromForm(rule, """
                {"sum":0.3,"train":0.1,"hotel":0.2,"meal":0,"start":"2026-09-01","end":"2026-09-01"}
                """)).isEmpty());
        assertTrue(ReviewRules.inspect(ReviewMaterials.fromForm(rule, """
                {"sum":100,"train":20,"hotel":20}
                """)).isEmpty());
    }

    @Test
    void sameUnitOnlyAndZeroQuantityIsLegitimate() {
        var form = form("""
                [{"field":"sum","type":"inputNumber","title":"合计金额（元）"},
                 {"field":"price","type":"inputNumber","title":"单价（元）"},
                 {"field":"count","type":"inputNumber","title":"数量","required":true}]
                """);
        String values = """
                {"sum":210,"price":80,"count":0}
                """;
        var notes = ReviewRules.inspect(ReviewMaterials.fromForm(form, values));
        assertEquals(1, notes.size());
        assertTrue(notes.getFirst().text().contains("单价 × 数量为 0元"));
        assertEquals("80 × 0 = 0元", notes.getFirst().calculation().expression());
        var tax = new Note("请说明合计金额（元）和单价（元）的计税口径不一致的原因？", List.of(1, 2));
        var product = new Note("请说明合计金额（元）和单价与数量的乘积为何不符？", List.of(1, 2, 3));
        var advice = ReviewAdvice.compose(ReviewMaterials.fromForm(form, values), List.of(tax, product));
        assertEquals(List.of(tax), advice.questions());
        assertEquals(1, advice.findings().getFirst().mergedQuestions());
        form.setFields(form.getFields().replace("单价（元）", "单价（万元）"));
        assertTrue(ReviewRules.inspect(ReviewMaterials.fromForm(form, values)).isEmpty());
    }

    @Test
    void amountKeepsEveryOperandAndOnlyMergesTheSameConflict() {
        var items = ReviewMaterials.fromForm(form("""
                [{"field":"train","type":"inputNumber","title":"交通费"},
                 {"field":"stay","type":"inputNumber","title":"住宿费"},
                 {"field":"meal","type":"inputNumber","title":"餐饮费"},
                 {"field":"sum","type":"inputNumber","title":"报销总金额"}]
                """), """
                {"train":100,"stay":200,"meal":50.01,"sum":350}
                """);
        var purpose = new Note("请说明交通费在报销总金额中的用途？", List.of(4, 1));
        var other = new Note("请说明交通费与住宿费相差较大的原因？", List.of(1, 2));
        var advice = ReviewAdvice.compose(items, List.of(
                new Note("请核对报销总金额与费用明细之间的差额？", List.of(4, 1)), purpose, other));
        var issue = advice.findings().getFirst();
        assertEquals(1, issue.mergedQuestions());
        assertEquals(List.of(4, 1, 2, 3), issue.slots());
        assertEquals("100 + 200 + 50.01 = 350.01", issue.calculation().expression());
        assertEquals("少了 0.01", issue.calculation().difference());
        assertEquals(List.of(purpose, other), advice.questions());
        assertEquals(3, advice.opinion().lines().count());
    }

    @Test
    void dateOrderAndOtherQuestionsAboutTheSamePeriodRemainDistinct() {
        var items = ReviewMaterials.fromForm(form("""
                [{"field":"start","type":"datePicker","title":"出发日期"},
                 {"field":"end","type":"datePicker","title":"返回日期"},
                 {"field":"reason","type":"input","title":"出差事由"}]
                """), """
                {"start":"2026-12-18","end":"2026-12-16","reason":"培训"}
                """);
        var duration = new Note("请说明出发日期与返回日期之间各项活动的先后顺序？", List.of(1, 2));
        var detail = new Note("请说明出发日期晚于出差事由中培训安排的原因？", List.of(1, 3));
        var advice = ReviewAdvice.compose(items, List.of(
                new Note("请说明返回日期早于出发日期的原因？", List.of(2, 1)), duration, detail));
        assertEquals(1, advice.findings().getFirst().mergedQuestions());
        assertEquals(List.of(duration, detail), advice.questions());
        assertEquals(3, advice.opinion().lines().count());
    }

    @Test
    void repeatedQuestionsStillRequireEveryReferenceToBeValid() {
        var items = ReviewMaterials.fromSummary(List.of(
                new WfBizViewField("采购物品", "办公椅"), new WfBizViewField("采购用途", "更换台式电脑")));
        var facts = new Facts(items.stream().map(ReviewMaterials.Item::material).toList(), () -> {});
        var question = new Note("请核对采购物品与采购用途？", List.of(1, 2));
        var reworded = new Note("请核对「采购物品」与「采购用途」？", List.of(2, 1));
        var reply = new Analysis(List.of(2), List.of(question, reworded, question));
        assertTrue(reply.valid(facts));
        assertFalse(new Analysis(List.of(2), List.of(question, new Note(question.text(), List.of(1, 3)))).valid(facts));
        var advice = ReviewAdvice.compose(items, reply.questions());
        assertEquals(List.of(question), advice.questions());
        assertEquals(question.text(), advice.opinion());
    }

    @Test
    void longDraftRetainsLastIssueAndOneSelectableSentencePerField() {
        var fields = IntStream.range(0, 9)
                .mapToObj(i -> """
                        {"field":"note%d","title":"%s\\n说明%d","type":"input","required":true}
                        """.formatted(i, "备注".repeat(26), i)).toList();
        var items = ReviewMaterials.fromForm(form("[" + String.join(",", fields) + "]"), "{}");
        var draft = ReviewAdvice.compose(items, List.of()).opinion();
        assertTrue(draft.length() > 500);
        assertEquals(9, draft.lines().count());
        assertTrue(draft.endsWith("说明8」。"));
    }

    @Test
    void choicesAreTranslatedAndFilesSecretsAndHiddenValuesNeverSent() {
        var form = form("""
                [{"type":"select","field":"category","title":"分类","options":[{"value":1,"label":"设备"}]},
                 {"type":"upload","field":"bill","title":"凭证","$required":true},
                 {"type":"input","field":"idCard","title":"身份证"},
                 {"type":"input","field":"privateValue","title":"内部","hidden":true},
                 {"type":"input","field":"reason","title":"原因"},
                 {"type":"datePicker","field":"day","title":"开票日期"}]
                """);
        var items = ReviewMaterials.fromForm(form, """
                {"category":1,"bill":[{"name":"涉密.pdf"}],"idCard":"证件","privateValue":"隐藏",
                 "reason":"联系电话 13000000000","day":"2026-02-29"}
                """);
        assertEquals(4, items.size());
        assertEquals("设备", items.getFirst().material().value());
        assertEquals(new Material(2, "凭证", "已提供", false), items.get(1).material());
        assertFalse(items.get(2).material().selectable());
        assertEquals(List.of(4), ReviewRules.inspect(items).getFirst().slots());
        assertTrue(WorkflowFormFields.read(form).fields().stream().noneMatch(f -> f.key().equals("bill")));
    }

    @Test
    void longRemarksAndUnrecognizedCurrencyRequireManualInspection() {
        var form = form("""
                [{"field":"summary","type":"input","title":"备注"},
                 {"field":"total","type":"inputNumber","title":"报销总额"},
                 {"field":"train","type":"inputNumber","title":"交通费"},
                 {"field":"hotel","type":"inputNumber","title":"住宿费"},
                 {"field":"meal","type":"inputNumber","title":"餐饮费（美元）"}]
                """);
        var items = ReviewMaterials.fromForm(form, """
                {"summary":"%s","total":500,"train":200,"hotel":200,"meal":10}
                """.formatted("申请说明".repeat(200)));
        assertTrue(ReviewRules.inspect(items).isEmpty());
        assertFalse(items.getFirst().material().selectable());
        assertTrue(items.getFirst().material().value().endsWith("…"));
    }

    @Test
    void businessDatesUseTheDisplayTimeZone() {
        var items = ReviewMaterials.fromSummary(List.of(
                new WfBizViewField("立项日期", "2026-01-01", WfBizViewField.Format.DATE),
                WfBizViewField.dateTime("开标时间", LocalDateTime.of(2025, 12, 31, 23, 59))));
        assertEquals("2025-12-31 23:59", items.getLast().material().value());
        assertEquals(List.of(1, 2), ReviewRules.inspect(items).getFirst().slots());
    }

    @Test
    void fabricatedEvidenceDecisionsAndUnsafeTextAreRejected() {
        var facts = new Facts(List.of(new Material(2, "项目名称", "采购", true)), () -> {});
        assertFalse(new Analysis(List.of(2, 2), List.of()).valid(facts));
        for (String text : List.of("请通过项目名称审核？", "请核对合同编号？", "请核实项目名称对应的500元？",
                "请补充项目名称<script>？", "请访问https://example.org确认项目名称？")) {
            assertFalse(new Analysis(List.of(2), List.of(new Note(text, List.of(2)))).valid(facts));
        }
    }
}
