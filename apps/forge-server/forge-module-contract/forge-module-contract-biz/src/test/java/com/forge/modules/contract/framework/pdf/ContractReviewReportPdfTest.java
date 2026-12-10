package com.forge.modules.contract.framework.pdf;

import com.forge.modules.contract.dto.ContractReviewDtos.Evidence;
import com.forge.modules.contract.dto.ContractReviewDtos.Finding;
import com.forge.modules.contract.dto.ContractReviewDtos.Level;
import com.forge.modules.contract.dto.ContractReviewDtos.Report;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ContractReviewReportPdfTest {
    private final ContractReviewReportPdf pdf = new ContractReviewReportPdf(new OpenHtmlToPdfClient());

    @Test
    void rendersChineseFindingsAndEscapedEvidenceAcrossPages() throws Exception {
        var findings = IntStream.rangeClosed(1, 20)
                .mapToObj(number -> new Finding(Level.HIGH, "交付条款 " + number, "未约定验收期限。",
                        "建议约定明确的交付和验收时间。", List.of(new Evidence(number, "交货后由 <b>买方</b> 验收。"))))
                .toList();
        var report = new Report(42L, 3, "test", "contract-review-v1", "通用", findings);

        try (var document = Loader.loadPDF(pdf.render(report, true))) {
            assertTrue(document.getNumberOfPages() > 1);
            String text = new PDFTextStripper().getText(document).replaceAll("(?U)\\s+", "");
            assertTrue(text.contains("合同评审报告"));
            assertTrue(text.contains("此报告对应的正文或评审规则已更新"));
            assertTrue(text.contains("高风险20"));
            assertTrue(text.contains("修改建议建议约定明确的交付和验收时间"));
            assertTrue(text.contains("原文摘录·第20段"));
            assertTrue(text.contains("交货后由<b>买方</b>验收"));
        }
    }
}
