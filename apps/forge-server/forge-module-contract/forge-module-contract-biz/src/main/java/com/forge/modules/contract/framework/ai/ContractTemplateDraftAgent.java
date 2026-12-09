package com.forge.modules.contract.framework.ai;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.agent.tools.ToolExecutionContext;
import com.forge.modules.ai.api.agent.AgentDefinition;
import com.forge.modules.ai.api.agent.AgentRunResult.ToolObservation;
import com.forge.modules.contract.dto.FieldDef;
import com.forge.modules.contract.dto.TemplateDtos;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** 根据启用的叶子分类和用户需求起草合同模板，供模板编辑器人工确认。 */
@Component
public class ContractTemplateDraftAgent implements AgentDefinition<ContractTemplateDraftAgent.Brief, ContractTemplateDraftAgent.Draft> {

    private static final Pattern FIELD_KEY = Pattern.compile("[a-zA-Z0-9_]{1,64}");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\h*(" + FIELD_KEY.pattern() + ")\\h*}}");
    private static final int MAX_FIELDS = 30;
    private static final String PLACEHOLDER_INSTRUCTIONS = """
            变量用在条款段落中，格式为 {{party_a}}，模板名称 name 写固定文本。
            fields 只列条款实际用到的变量，每个 key 只列一次，key 使用 ASCII 字母、数字或下划线。
            """;
    private static final Spec SPEC = new Spec("contract-template-draft", "合同模板起草", "contract.template.draft",
            "contract-category", """
            根据合同分类与用户给出的需求，编写可重复使用的中文合同模板初稿。
            优先覆盖用户指定的条款。未约定的主体、金额、日期和其他需要逐份填写的值请用变量，避免虚构具体值。
            输出模板名称 name、条款 sections 和变量 fields。每个条款含 heading 和 paragraphs，均使用纯文本。
            通常使用 4 至 8 个条款，每条 1 至 3 段。正文用 {{party_a}} 这样的变量占位符，标题只写纯文本。
            每个正文变量恰好对应一个 fields 定义，可在多处引用同一个变量。定义含 key、label、type、required，
            type 只能为 TEXT、TEXTAREA、NUMBER、DATE。key 用 ASCII 字母、数字或下划线。
            """, List.of(), 1, 1, 55);

    /** 服务端已核对分类的生成请求。templateName 为空表示未保存的新模板。 */
    public record Brief(long categoryId, String categoryName, String requirements, String templateName) {}

    /** 模型产出的纯文本内容。验收确认占位符可解析，预览以内容引用生成有效字段。 */
    public record Draft(String name, List<Section> sections, List<Variable> fields) {
        public Draft {
            name = singleLine(name, 100);
            sections = List.copyOf(sections);
            fields = List.copyOf(fields);
            if (sections.isEmpty() || sections.size() > 12 || fields.size() > MAX_FIELDS) {
                throw new IllegalArgumentException("模板条款或变量数量无效");
            }
        }

        /** 把已验收的结构渲染为可编辑的正文、变量芯片和签署区，普通内容始终按文本转义。 */
        public TemplateDtos.DraftPreview toPreview() {
            var doc = Jsoup.parseBodyFragment("");
            doc.outputSettings().prettyPrint(false);
            Element body = doc.body();
            body.appendElement("h1").text(name);
            var definitions = new HashMap<String, Variable>();
            fields.forEach(field -> definitions.putIfAbsent(field.key(), field));
            // 以正文中的实际引用为准，按首次出现记录变量，未引用的定义不会进入编辑器。
            var used = new LinkedHashMap<String, Variable>();
            for (Section section : sections) {
                renderText(body.appendElement("h2"), section.heading(), definitions, used);
                for (String paragraph : section.paragraphs()) {
                    renderText(body.appendElement("p"), paragraph, definitions, used);
                }
            }
            appendSigningArea(body);
            return new TemplateDtos.DraftPreview(name, body.html(), used.values().stream().map(Variable::toFieldDef).toList());
        }

        /** 补齐只有占位符的字段，用原标识作为名称，并要求后续填写，避免信息缺失。 */
        private static void renderText(Element element, String text, Map<String, Variable> definitions, Map<String, Variable> used) {
            var matcher = PLACEHOLDER.matcher(text);
            int offset = 0;
            while (matcher.find()) {
                element.appendText(text.substring(offset, matcher.start()));
                String key = matcher.group(1);
                var field = used.computeIfAbsent(key, name -> {
                    var defined = definitions.get(name);
                    return defined == null ? new Variable(name, name, VariableType.TEXT, true) : defined;
                });
                element.appendElement("span").attr("data-field", key).addClass("ct-var").text(field.label());
                offset = matcher.end();
            }
            element.appendText(text.substring(offset));
        }

        /** 版式由服务端补齐，空白段落经过编辑器序列化后仍能在 PDF 中保留盖章空间。 */
        private static void appendSigningArea(Element body) {
            body.appendElement("h2").text("合同签署");
            Element table = body.appendElement("table").appendElement("tbody");
            Element parties = table.appendElement("tr");
            Element signing = table.appendElement("tr");
            for (String party : List.of("甲方", "乙方")) {
                parties.appendElement("th").appendElement("p").text(party);
                Element cell = signing.appendElement("td");
                cell.appendElement("p").text("名称：________________");
                cell.appendElement("p").text("签字：________________");
                cell.appendElement("p").text("盖章处：");
                // 默认字号和行距下，六行空白可预留约 43 mm 的实体印章高度。
                for (int line = 0; line < 6; line++) {
                    cell.appendElement("p");
                }
                cell.appendElement("p").text("签署日期：____年__月__日");
            }
        }
    }

    /** 一个条款的标题与顺序排列的段落。 */
    public record Section(String heading, List<String> paragraphs) {
        public Section {
            heading = singleLine(heading, 100);
            paragraphs = List.copyOf(paragraphs);
            if (paragraphs.isEmpty() || paragraphs.size() > 5) {
                throw new IllegalArgumentException("条款段落数量无效");
            }
            paragraphs = paragraphs.stream().map(text -> singleLine(text, 600)).toList();
        }
    }

    /** 起草时支持的基础变量类型。编辑器可继续调整为其他合同字段类型。 */
    public enum VariableType { TEXT, TEXTAREA, NUMBER, DATE }

    /** 正文变量的唯一标识、显示名、控件类型及必填属性。 */
    public record Variable(String key, String label, VariableType type, boolean required) {
        public Variable {
            if (key == null || !FIELD_KEY.matcher(key).matches()) {
                throw new IllegalArgumentException("变量标识无效");
            }
            label = singleLine(label, 100);
            Objects.requireNonNull(type);
        }

        private FieldDef toFieldDef() {
            var field = new FieldDef();
            field.setKey(key);
            field.setLabel(label);
            field.setType(type.name().toLowerCase(Locale.ROOT));
            field.setRequired(required);
            return field;
        }
    }

    @Override public Spec spec() { return SPEC; }
    @Override public Class<Draft> resultType() { return Draft.class; }
    /** 文本草拟使用单次生成，采用支持的快速模型选项减少等待。 */
    @Override public boolean preferFastResponse() { return true; }

    @Override
    public Input prepare(Brief brief, ToolExecutionContext scope) {
        if (!Long.toString(brief.categoryId()).equals(scope.resourceId())) {
            throw new BusinessException(403, "合同分类与授权范围不符");
        }
        // 实际起草指令随本次调用附上，已存的管理端提示词也能使用同一签署版式。
        String templateContext = brief.templateName() == null ? "" : "\n当前模板名称：" + brief.templateName();
        return new Input(PLACEHOLDER_INSTRUCTIONS + "签字、盖章和日期的填写区由系统在末尾排版。正文保留签署方式与生效约定。\n"
                + "合同分类：" + brief.categoryName() + templateContext + "\n起草需求：\n" + brief.requirements().strip(), List.of());
    }

    @Override
    public Completion verifyResult(Brief brief, Draft result, List<ToolObservation> observations) {
        if (hasBraces(result.name())) {
            return Completion.reject("模板名称包含占位符，名称必须是固定文本");
        }
        Set<String> used = new HashSet<>();
        for (Section section : result.sections()) {
            if (!collectPlaceholders(section.heading(), used)) {
                return Completion.reject("条款标题包含无法识别的变量占位符");
            }
            for (String paragraph : section.paragraphs()) {
                if (!collectPlaceholders(paragraph, used)) {
                    return Completion.reject("条款正文包含无法识别的变量占位符");
                }
            }
        }
        return used.size() <= MAX_FIELDS ? Completion.accept("已生成待编辑的合同模板初稿，并校验变量引用")
                : Completion.reject("合同模板引用的变量不能超过 30 个");
    }

    /** 验收仅拒绝无法解释的占位符，变量定义在渲染预览时按正文引用补齐。 */
    private static boolean collectPlaceholders(String text, Set<String> used) {
        var matcher = PLACEHOLDER.matcher(text);
        if (hasBraces(matcher.replaceAll(""))) {
            return false;
        }
        matcher.reset().results().forEach(match -> used.add(match.group(1)));
        return true;
    }

    private static boolean hasBraces(String text) {
        return text.indexOf('{') >= 0 || text.indexOf('}') >= 0;
    }

    private static String singleLine(String value, int maxLength) {
        if (value == null || value.isBlank() || value.length() > maxLength || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("模板文本为空、超长或包含控制字符");
        }
        return value.strip();
    }
}
