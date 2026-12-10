package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.contract.dto.ContractReviewDtos.Evidence;
import com.forge.modules.contract.dto.ContractReviewDtos.Level;
import com.forge.modules.contract.dto.ContractReviewDtos.Paragraph;
import com.forge.modules.contract.framework.ai.ContractReviewAgent.Candidate;
import com.forge.modules.contract.framework.ai.ContractReviewAgent.Kind;
import com.forge.modules.contract.framework.ai.ContractReviewAgent.Reply;
import com.forge.modules.contract.framework.ai.ContractReviewAgent.ReviewInput;
import com.forge.modules.contract.framework.ai.ContractReviewPolicy.Topic;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContractReviewAgentTest {
    private final ContractReviewAgent agent = new ContractReviewAgent(JsonMapper.shared());

    @Test
    void extractsParagraphAndTableAnchorsWithoutIncludingNonTextContent() {
        var document = ContractReviewDocument.parse("""
                <h2>交付条款</h2><div>到货后付款<br>记录批次</div>
                <table><tr><td><p>验收</p></td><td>五个工作日</td></tr></table>
                <img src="http://example.test/sample.png"><script>隐藏脚本</script>
                """);
        assertEquals(List.of(new Paragraph(1, "交付条款"), new Paragraph(2, "到货后付款"),
                new Paragraph(3, "记录批次"), new Paragraph(4, "验收 | 五个工作日")), document.paragraphs());
        assertEquals(List.of(document.paragraphs()), document.workItems());
        assertThrows(BusinessException.class, () -> ContractReviewDocument.parse("<img src='scan.png'>"));
        assertThrows(BusinessException.class, () -> ContractReviewDocument.parse("<p>" + "字".repeat(24_001) + "</p>"));
    }

    @Test
    void rejectsInventedQuotesRepeatedConflictEvidenceAndPrematureMissingClauses() {
        var paragraphs = List.of(new Paragraph(1, "到货后付款"), new Paragraph(2, "验收后付款"));
        var section = new ReviewInput(5L, "采购", ContractReviewPolicy.PROCUREMENT, paragraphs.subList(0, 1), false);
        var whole = new ReviewInput(5L, "采购", ContractReviewPolicy.PROCUREMENT, paragraphs, true);
        assertTrue(accepted(section, Kind.AMBIGUITY, new Evidence(1, "到货后付款")));
        assertFalse(accepted(section, Kind.AMBIGUITY, new Evidence(1, "付款分两次")));
        assertFalse(accepted(section, Kind.AMBIGUITY, new Evidence(2, "到货后付款")));
        assertFalse(accepted(section, Kind.AMBIGUITY, new Evidence(2, "")));
        assertFalse(accepted(whole, Kind.CONFLICT, new Evidence(1, "到货后付款"), new Evidence(1, "到货后付款")));
        assertTrue(accepted(whole, Kind.CONFLICT, new Evidence(1, "到货后付款"), new Evidence(2, "验收后付款")));
        assertFalse(accepted(section, Kind.MISSING));
        assertTrue(accepted(whole, Kind.MISSING));
    }

    @Test
    void derivesReportQuotesFromParagraphReferencesAndNormalizesOnlyWhitespace() {
        var paragraphs = List.of(new Paragraph(1, "到货后 10 日付款。"), new Paragraph(2, "验收后付款。"));
        var review = new ReviewInput(5L, "采购", ContractReviewPolicy.PROCUREMENT, paragraphs, true);
        var reply = new Reply(List.of(new Candidate(Topic.PAYMENT, Kind.CONFLICT, Level.HIGH, "付款时点待确认",
                "请明确付款触发条件", List.of(new Evidence(1, "到货后\n10 日付款"), new Evidence(2, "")))));

        assertTrue(agent.verifyResult(review, reply, List.of()).accepted());
        assertEquals(List.of(new Evidence(1, "到货后 10 日付款"), new Evidence(2, "验收后付款。")),
                reply.toFindings(paragraphs).getFirst().evidence());
        assertFalse(accepted(review, Kind.AMBIGUITY, new Evidence(1, "到货后 15 日付款")));
        assertFalse(accepted(review, Kind.CONFLICT, new Evidence(1, ""), new Evidence(1, "10 日付款")));
        assertTrue(accepted(review, Kind.MISSING, new Evidence(1, "")));
    }

    @Test
    void selectsCategorySpecificChecklistAndFallsBackToGeneral() {
        assertEquals(ContractReviewPolicy.CONFIDENTIALITY, ContractReviewPolicy.fromCategory("BM"));
        assertEquals(ContractReviewPolicy.GENERAL, ContractReviewPolicy.fromCategory("CUSTOM"));
        var nda = new ReviewInput(5L, "保密协议", ContractReviewPolicy.CONFIDENTIALITY,
                List.of(new Paragraph(1, "乙方对资料保密")), true);
        assertFalse(accepted(nda, Kind.MISSING));
        assertTrue(agent.verifyResult(nda, new Reply(List.of(new Candidate(Topic.CONFIDENTIALITY, Kind.MISSING,
                Level.MEDIUM, "待确认保密例外", "请核对排除情形", List.of()))), List.of()).accepted());
    }

    private boolean accepted(ReviewInput input, Kind kind, Evidence... evidence) {
        return agent.verifyResult(input, new Reply(List.of(new Candidate(Topic.PAYMENT, kind, Level.MEDIUM,
                "付款条件待确认", "请确认付款条件", List.of(evidence)))), List.of()).accepted();
    }
}
