package com.forge.modules.contract.framework.pdf;

import com.forge.modules.contract.dto.ContractReviewDtos.Finding;
import com.forge.modules.contract.dto.ContractReviewDtos.Level;
import com.forge.modules.contract.dto.ContractReviewDtos.Report;
import com.forge.modules.contract.enums.PaperMarginPreset;
import com.forge.modules.contract.enums.PaperOrientation;
import com.forge.modules.contract.enums.PaperSize;
import lombok.RequiredArgsConstructor;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.util.EnumMap;

/** 将已核验的合同评审报告排成可打印的 A4 文档。 */
@Component
@RequiredArgsConstructor
public class ContractReviewReportPdf {
    private final PdfRenderClient renderer;

    /** 渲染风险、修改建议和历史原文摘录，支持中文和多页。 */
    public byte[] render(Report report, boolean stale) {
        var html = Document.createShell("");
        // 保留合同文本的原始换行，避免生成的 HTML 缩进被渲染成引用间的空行。
        html.outputSettings().prettyPrint(false);
        var document = html.body().appendElement("div")
                .attr("style", "font-family:'Noto Sans SC';font-size:11pt;line-height:1.6;color:#192c40;word-wrap:break-word");
        var heading = document.appendElement("div")
                .attr("style", "border-bottom:2pt solid #2463a5;padding-bottom:12pt;margin-bottom:14pt;page-break-inside:avoid");
        heading.appendElement("h1").attr("style", "text-align:left;font-size:23pt;margin:0 0 6pt").text("合同评审报告");
        heading.appendElement("div").text("合同 ID " + report.contractId() + "　·　模板版本 " + report.templateVersionNo());
        heading.appendElement("div").text(report.reviewProfile() + "评审清单　·　" + report.rulesVersion());
        heading.appendElement("div").attr("style", "margin-top:4pt;color:#4c627a")
                .text("评审范围为合同正文文本，图片和附件待人工核对。");

        if (stale) {
            document.appendElement("p").attr("style", "background:#fff4de;color:#754c0f;padding:8pt;text-align:left")
                    .text("此报告对应的正文或评审规则已更新。历史原文摘录以评审时的版本为准。");
        }

        var counts = new EnumMap<Level, Integer>(Level.class);
        report.findings().forEach(finding -> counts.merge(finding.level(), 1, Integer::sum));
        document.appendElement("p").attr("style", "padding:8pt;background:#eef4fa;text-align:left;page-break-after:avoid")
                .text("风险项 " + report.findings().size() + " 条　·　高风险 " + counts.getOrDefault(Level.HIGH, 0)
                        + "　·　中风险 " + counts.getOrDefault(Level.MEDIUM, 0) + "　·　低风险 " + counts.getOrDefault(Level.LOW, 0));

        if (report.findings().isEmpty()) {
            document.appendElement("p").text("本次检查未发现问题。");
        }
        for (int i = 0; i < report.findings().size(); i++) {
            appendFinding(document, report.findings().get(i), i + 1);
        }
        return renderer.render(document.outerHtml(), PaperSize.A4, null, null, PaperOrientation.PORTRAIT, PaperMarginPreset.NORMAL);
    }

    /** 所有合同和模型文本通过 DOM 文本节点写入，避免在 PDF 中执行或加载文本内的标记。 */
    private void appendFinding(Element document, Finding finding, int number) {
        var section = document.appendElement("div")
                .attr("style", "margin-top:12pt;padding-top:7pt;border-top:1pt solid #cfdae7;page-break-inside:avoid");
        String severity = switch (finding.level()) {
            case HIGH -> "高风险";
            case MEDIUM -> "中风险";
            case LOW -> "低风险";
        };
        var title = section.appendElement("h2").attr("style", "font-size:13pt;margin:0 0 4pt;page-break-after:avoid");
        title.appendElement("span").attr("style", "color:#426387").text(number + ". " + severity + "　");
        title.appendText(finding.topic());
        section.appendElement("p").attr("style", "text-align:left").text(finding.issue());
        var suggestion = section.appendElement("p").attr("style", "text-align:left");
        suggestion.appendElement("strong").text("修改建议　");
        suggestion.appendText(finding.suggestion());
        for (var evidence : finding.evidence()) {
            var quote = section.appendElement("blockquote")
                    .attr("style", "margin:5pt 0 0;padding:3pt 0 3pt 8pt;border-left:2pt solid #a1b5cc;color:#42566c");
            quote.appendElement("div").attr("style", "font-size:9pt").text("原文摘录 · 第 " + evidence.paragraph() + " 段");
            quote.appendElement("div").attr("style", "word-wrap:break-word").text(evidence.quote());
        }
    }
}
