package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.contract.dto.ContractReviewDtos.Paragraph;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeFilter;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 生成审核与报告共用的纯文本定位编号，并按文本容量划分可续跑的工作项。 */
final class ContractReviewDocument {
    private static final int MAX_DOCUMENT_CHARS = 24_000;
    private static final int MAX_PARAGRAPHS = 360;
    private static final int WORK_CHARS = 4_000;
    private static final int WORK_PARAGRAPHS = 35;
    private static final Pattern TEXT_WHITESPACE = Pattern.compile("[\\s\\p{Zs}]+");
    private final List<Paragraph> paragraphs;

    private ContractReviewDocument(List<Paragraph> paragraphs) {
        this.paragraphs = List.copyOf(paragraphs);
    }

    /** 按段落、标题、显式换行和表格行抽取正文。单元格按原顺序保留。 */
    static ContractReviewDocument parse(String html) {
        var body = Jsoup.parseBodyFragment(html).body();
        body.select("script,style,img").remove();
        var paragraphs = new ArrayList<Paragraph>();
        var buffer = new StringBuilder();
        body.filter(new NodeFilter() {
            @Override
            public FilterResult head(Node node, int depth) {
                if (node instanceof TextNode text) {
                    buffer.append(text.getWholeText());
                } else if (node instanceof Element element) {
                    if ("tr".equals(element.normalName())) {
                        flush(buffer, paragraphs);
                        buffer.append(element.children().stream().map(Element::text).collect(Collectors.joining(" | ")));
                        flush(buffer, paragraphs);
                        return FilterResult.SKIP_CHILDREN;
                    }
                    if (element.isBlock() || "br".equals(element.normalName())) flush(buffer, paragraphs);
                }
                return FilterResult.CONTINUE;
            }

            @Override
            public FilterResult tail(Node node, int depth) {
                if (node instanceof Element element && element.isBlock()) flush(buffer, paragraphs);
                return FilterResult.CONTINUE;
            }
        });
        if (paragraphs.isEmpty()) throw new BusinessException(400, "合同没有可评审的正文文本");
        if (paragraphs.size() > MAX_PARAGRAPHS || paragraphs.stream().mapToInt(p -> p.text().length()).sum() > MAX_DOCUMENT_CHARS) {
            throw new BusinessException(400, "合同正文超过本版评审上限（24000 字符或 360 个文本块）");
        }
        return new ContractReviewDocument(paragraphs);
    }

    private static void flush(StringBuilder buffer, List<Paragraph> paragraphs) {
        String text = TEXT_WHITESPACE.matcher(buffer).replaceAll(" ").strip();
        buffer.setLength(0);
        // 极长的单段也按工作项预算切开，保留完整文本和连续编号。
        for (int start = 0; start < text.length();) {
            int end = Math.min(start + WORK_CHARS, text.length());
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            paragraphs.add(new Paragraph(paragraphs.size() + 1, text.substring(start, end)));
            start = end;
        }
    }

    List<Paragraph> paragraphs() {
        return paragraphs;
    }

    /** 短合同一次完成全文检查。长合同先逐批评审，最后用全文复核跨条款问题。 */
    List<List<Paragraph>> workItems() {
        var items = new ArrayList<List<Paragraph>>();
        int start = 0;
        int chars = 0;
        for (int index = 0; index < paragraphs.size(); index++) {
            int length = paragraphs.get(index).text().length();
            if (index > start && (chars + length > WORK_CHARS || index - start == WORK_PARAGRAPHS)) {
                items.add(paragraphs.subList(start, index));
                start = index;
                chars = 0;
            }
            chars += length;
        }
        if (!items.isEmpty()) items.add(paragraphs.subList(start, paragraphs.size()));
        items.add(paragraphs);
        return List.copyOf(items);
    }
}
