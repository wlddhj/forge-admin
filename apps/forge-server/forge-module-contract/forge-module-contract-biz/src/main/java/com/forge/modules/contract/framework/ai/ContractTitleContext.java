package com.forge.modules.contract.framework.ai;

import com.forge.modules.contract.dto.FieldDef;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** 能参与合同命名的业务事实。主题和类型缺失时使用空字符串。 */
public record ContractTitleContext(String topic, String contractType) {
    private static final List<Set<String>> TOPIC_FIELDS = List.of(
            Set.of("projectname", "projecttitle", "项目名称", "项目名", "项目标题", "工程名称"),
            Set.of("contractsubject", "subject", "subjectname", "合同标的", "合同标的名称", "标的名称", "标的物名称"),
            Set.of("purchaseitem", "purchaseitemname", "procurementitem", "goodsname", "productname", "itemname",
                    "servicename", "servicetopic", "采购标的", "采购项目", "采购内容", "采购品名", "物资名称", "商品名称", "产品名称", "服务名称", "服务项目", "服务内容"));
    private static final Set<String> TEXT_TYPES = Set.of(FieldDef.TYPE_TEXT, FieldDef.TYPE_TEXTAREA, FieldDef.TYPE_SELECT);
    private static final Pattern FORMAT = Pattern.compile("[\\p{P}\\p{Z}\\s]+");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final Pattern ANNUAL_PREFIX = Pattern.compile("^(?:19|20)[0-9]{2}年(?:度)?");
    private static final Pattern PLACEHOLDER = Pattern.compile("(?i)(?:测试|待定|待填写|待补充|未填写|未命名|占位|不详|暂无|无|其他|某某|x{2,}|n/?a)");
    private static final Pattern TEMPLATE_END = Pattern.compile("(?:模板|模版|范本|示例)$");
    private static final Pattern UNUSABLE_TOPIC = Pattern.compile("(?i)(?:https?://|@|[¥￥]|[0-9]{7,})");
    private static final List<String> KNOWN_TYPES = List.of("建设工程合同", "技术开发合同", "劳务派遣协议",
            "劳动合同", "保密协议", "采购合同", "销售合同", "服务合同", "借款合同", "租赁合同", "委托合同", "承揽合同", "买卖合同");

    /** 从锁定模板的字段定义和值中只投影命名所需的主题，类型优先采用业务分类。 */
    static ContractTitleContext from(String original, String category, String template, List<FieldDef> definitions, Map<String, Object> values) {
        String templateTitle = TEMPLATE_END.matcher(Objects.toString(template, "").strip()).replaceFirst("").strip();
        String type = categoryType(category);
        if (type.isEmpty()) {
            type = KNOWN_TYPES.stream().filter(templateTitle::endsWith).findFirst()
                    .orElseGet(() -> KNOWN_TYPES.stream().filter(original.strip()::endsWith).findFirst().orElse(""));
        }
        String topic = findTopic(definitions, values);
        if (topic.isEmpty() && !type.isEmpty() && templateTitle.endsWith(type)) {
            topic = cleanTopic(templateTitle.substring(0, templateTitle.length() - type.length()));
        }
        return new ContractTitleContext(topic, type);
    }

    /** 将原标题中明确的年度与已确认的主题和类型组合。 */
    String suggestedTitle(String original) {
        String core = coreTitle();
        String year = annualPrefix(original);
        return core.isEmpty() || comparisonKey(core).contains(comparisonKey(year)) ? core : year + core;
    }

    /** 合并主题和类型时保留重叠词一次，例如桌椅采购加采购合同。 */
    private String coreTitle() {
        if (topic.endsWith(contractType)) {
            return topic;
        }
        for (int count = Math.min(topic.length(), contractType.length()); count > 0; count--) {
            if (topic.endsWith(contractType.substring(0, count))) {
                return topic + contractType.substring(count);
            }
        }
        return topic + contractType;
    }

    /** 校验非原样返回的建议。业务主题、合同类型和数字均须有本次事实支持。 */
    boolean supports(String original, String suggestion) {
        String key = comparisonKey(suggestion);
        if (sameTitle(original, suggestion)) {
            return true;
        }
        if (key.isEmpty() || PLACEHOLDER.matcher(key).matches() || TEMPLATE_END.matcher(suggestion).find()
                || suggestion.startsWith("标题：") || suggestion.startsWith("标题:") || suggestion.startsWith("建议标题")) {
            return false;
        }
        if ((!topic.isEmpty() && !key.contains(comparisonKey(topic)))
                || (!contractType.isEmpty() && !key.endsWith(comparisonKey(contractType)))) {
            return false;
        }
        if (!key.contains(comparisonKey(annualPrefix(original)))) {
            return false;
        }
        if (!topic.isEmpty() && !contractType.isEmpty() && !hasSupportedModifiers(original, key)) {
            return false;
        }
        String evidence = normalized(original) + " " + normalized(topic) + " " + normalized(contractType);
        var numbers = NUMBER.matcher(evidence).results().map(match -> match.group()).toList();
        return NUMBER.matcher(normalized(suggestion)).results().allMatch(match -> numbers.contains(match.group()));
    }

    /** 忽略空白、标点和全半角差异，减少纯排版变化产生的待办。 */
    static boolean sameTitle(String original, String suggestion) {
        return comparisonKey(original).equals(comparisonKey(suggestion));
    }

    /** 主题和类型均已确定时，只允许保留来自原标题的项目限定词等额外信息。 */
    private boolean hasSupportedModifiers(String original, String suggestion) {
        int suffixLength = comparisonKey(contractType).length();
        String expected = comparisonKey(coreTitle());
        String stem = expected.substring(0, expected.length() - suffixLength);
        String candidate = suggestion.substring(0, suggestion.length() - suffixLength);
        int start = candidate.indexOf(stem);
        String originalKey = comparisonKey(original);
        return start >= 0 && originalKey.contains(candidate.substring(0, start))
                && originalKey.contains(candidate.substring(start + stem.length()));
    }

    private static String findTopic(List<FieldDef> definitions, Map<String, Object> values) {
        if (definitions == null || values == null) {
            return "";
        }
        for (Set<String> aliases : TOPIC_FIELDS) {
            for (FieldDef field : definitions) {
                if (field != null && field.getKey() != null && field.getType() != null && TEXT_TYPES.contains(field.getType())
                        && (aliases.contains(comparisonKey(field.getKey())) || aliases.contains(comparisonKey(field.getLabel())))
                        && values.get(field.getKey()) instanceof String value) {
                    String topic = cleanTopic(value);
                    if (!topic.isEmpty()) {
                        return topic;
                    }
                }
            }
        }
        return "";
    }

    private static String categoryType(String category) {
        String type = Objects.toString(category, "").strip();
        if (type.length() <= 2 || type.length() > 24 || type.chars().anyMatch(Character::isISOControl)
                || !(type.endsWith("合同") || type.endsWith("协议"))) {
            return "";
        }
        String kind = type.substring(0, type.length() - 2);
        return PLACEHOLDER.matcher(kind).matches() || "通用".equals(kind) ? "" : type;
    }

    /** 空白、占位和明显无法用于命名的值返回空字符串。 */
    static String cleanTopic(String raw) {
        String value = raw.strip();
        String key = comparisonKey(value);
        return key.isEmpty() || value.length() > 60 || value.chars().anyMatch(Character::isISOControl)
                || PLACEHOLDER.matcher(key).matches() || NUMBER.matcher(key).matches()
                || UNUSABLE_TOPIC.matcher(normalized(value)).find() ? "" : value;
    }

    private static String normalized(String text) {
        return Normalizer.normalize(Objects.toString(text, ""), Normalizer.Form.NFKC);
    }

    private static String comparisonKey(String text) {
        return FORMAT.matcher(normalized(text)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static String annualPrefix(String title) {
        var match = ANNUAL_PREFIX.matcher(normalized(title).strip());
        return match.find() ? match.group() : "";
    }
}
