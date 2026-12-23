package com.forge.modules.workflow.framework.ai.form;

import cn.hutool.crypto.digest.DigestUtil;
import com.forge.common.exception.BusinessException;
import com.forge.modules.workflow.entity.WfForm;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 从后端保存的 form-create 规则提取静态字段。浏览器、模型均不能声明新的变量、选项或约束。 */
public final class WorkflowFormFields {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RESERVED = Set.of("initiator", "initiatorName", "businessKey", "urgent",
            "priority", "processDefinitionId", "startUserSelectActors", "constructor", "prototype", "toString");
    private static final Set<String> LAYOUT = Set.of("row", "col", "div", "card", "fcRow", "fcCol", "fcDiv",
            "fcCard", "el-row", "el-col", "el-card");
    private static final Pattern DAY = Pattern.compile(
            "([1-9]\\d{3})\\s*(年|[-/.])\\s*(\\d{1,2})\\s*(月|[-/.])\\s*(\\d{1,2})\\s*(日?)");
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9]\\d{0,14})(?:\\.\\d{1,8})?");
    private static final int MAX_LENGTH = 500;

    private WorkflowFormFields() {}

    /** 基于持久化内容计算版本，避免同秒多次保存绕过校验。与浏览器正在展示的表单详情比对。 */
    public static String version(WfForm form) {
        return DigestUtil.sha256Hex(JSON.writeValueAsString(new Object[] {
                form.getId(), form.getStatus(), form.getName(), form.getConf(), form.getFields(),
                String.valueOf(form.getUpdateTime())
        }));
    }

    /** 可供本人勾选的选项。模型只见 label，实际值保留设计器的字符串或数字类型。 */
    public record Option(String label, Object value) {}

    /** 包含服务端校验所需的静态约束。长度按字符、日期按日，精度为允许的小数位数。 */
    public record Field(String key, String label, String type, boolean required, List<Option> options,
                        int maxLength, BigDecimal min, BigDecimal max, int precision) {
        /** 提取和人工编辑共用校验。日期、数字只做确定性转换，选项只允许按唯一名称解析。 */
        public Object parse(String raw) {
            if (raw == null || raw.isBlank() || raw.length() > maxLength) return null;
            String value = raw.strip();
            return switch (type) {
                case "text" -> value;
                case "date" -> day(value);
                case "choice" -> options.stream().filter(o -> o.label().equals(value)).map(Option::value)
                        .findFirst().orElse(null);
                case "number" -> {
                    if (!NUMBER.matcher(value).matches()) yield null;
                    BigDecimal n = new BigDecimal(value);
                    if (n.stripTrailingZeros().scale() > precision || n.precision() > 15
                            || min != null && n.compareTo(min) < 0 || max != null && n.compareTo(max) > 0) yield null;
                    yield n;
                }
                default -> null;
            };
        }

        private static String day(String value) {
            var match = DAY.matcher(value);
            if (!match.matches()) return null;
            if ("年".equals(match.group(2))) {
                if (!"月".equals(match.group(4))) return null;
            } else if (!match.group(2).equals(match.group(4)) || !match.group(6).isEmpty()) return null;
            try {
                return LocalDate.of(Integer.parseInt(match.group(1)), Integer.parseInt(match.group(3)),
                        Integer.parseInt(match.group(5))).toString();
            } catch (DateTimeException invalid) {
                return null;
            }
        }
    }

    /** skipped 仅用于页面提示，不发送给模型。 */
    public record Schema(List<Field> fields, List<String> skipped) {}

    /** 兼容设计器的 JSON 字符串数组和直接保存的对象数组。规则不可信时只关闭辅助功能。 */
    public static Schema read(WfForm form) {
        return read(form, false);
    }

    /** 审核允许额外判断附件有无，不能据此开放智能填表写入附件。 */
    public static Schema readForReview(WfForm form) {
        return read(form, true);
    }

    private static Schema read(WfForm form, boolean review) {
        try {
            JsonNode fields = JSON.readTree(form.getFields());
            if (!fields.isArray()) throw new IllegalArgumentException();
            var result = new ArrayList<Field>();
            var skipped = new ArrayList<String>();
            var keys = new HashSet<String>();
            var targets = new HashSet<String>();
            collect(fields, result, skipped, keys, targets, 0, review);
            // 控制项可能排在被控字段之后，收齐配置后统一排除跨布局引用。
            for (Field field : result) {
                if (targets.contains(field.key())) skipped.add(field.label());
            }
            result.removeIf(field -> targets.contains(field.key()));
            return new Schema(List.copyOf(result), List.copyOf(skipped));
        } catch (RuntimeException invalid) {
            throw new BusinessException("表单字段格式异常或存在重复标识，请先检查表单设计");
        }
    }

    private static void collect(JsonNode rules, List<Field> fields, List<String> skipped,
                                Set<String> keys, Set<String> targets, int depth, boolean review) {
        if (depth > 8) throw new IllegalArgumentException();
        for (var item : rules) {
            JsonNode rule = item.isString() ? JSON.readTree(item.asString()) : item;
            if (!rule.isObject()) continue;
            String key = rule.path("field").asString("");
            String label = rule.path("title").asString("").strip();
            String type = rule.path("type").asString("");
            var props = rule.path("props");
            var control = rule.path("control");
            if (control.isObject()) addTargets(control, targets);
            else if (control.isArray()) control.forEach(itemControl -> addTargets(itemControl, targets));
            if (!key.isBlank() && !keys.add(key)) throw new IllegalArgumentException();
            // 只下钻静态布局。子表、联动、隐藏及动态可编辑性不能依据表面类型推断。
            if (active(rule.path("hidden")) || rule.has("display") && !rule.path("display").asBoolean(false)
                    || active(rule.path("disabled")) || active(props.path("disabled"))
                    || active(props.path("readonly")) || active(props.path("readOnly")) || active(rule.path("readonly"))
                    || active(control) || active(rule.path("computed"))
                    || active(rule.path("effect").path("fetch")) || active(rule.path("link"))) {
                if (!label.isBlank()) skipped.add(label);
                continue;
            }
            if (LAYOUT.contains(type) && rule.path("children").isArray()) {
                collect(rule.path("children"), fields, skipped, keys, targets, depth + 1, review);
                continue;
            }
            if (key.isBlank()) continue;
            var field = field(rule, key, label, type, props, review);
            if (field != null) fields.add(field);
            else if (!label.isBlank()) skipped.add(label);
        }
    }

    /** form-create 允许 control 为单个条件或数组，rule 的字符串成员指向受控字段。 */
    private static void addTargets(JsonNode control, Set<String> targets) {
        for (var target : control.path("rule")) {
            if (target.isString()) targets.add(target.asString());
        }
    }

    private static boolean active(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) return false;
        if (value.isContainer()) return !value.isEmpty();
        return value.isString() ? !value.asString().isBlank() : value.asBoolean(true);
    }

    private static Field field(JsonNode rule, String key, String label, String type, JsonNode props, boolean review) {
        if (!key.matches("[a-zA-Z][a-zA-Z0-9_]{0,79}") || RESERVED.contains(key)
                || label.isBlank() || label.length() > 80) return null;
        String subtype = props.path("type").asString("");
        // 设计器也会将数字框保存为 input + props.type=number，统一沿用 inputNumber 的步长限制和数值校验。
        String control = "input".equals(type) && "number".equals(subtype) ? "inputNumber" : type;
        String kind = switch (control) {
            case "upload", "fileUpload", "FileUpload" -> review ? "attachment" : "";
            case "input" -> Set.of("", "text", "textarea").contains(subtype) ? "text" : "";
            case "inputNumber" -> !active(props.path("stepStrictly")) ? "number" : "";
            case "datePicker" -> Set.of("", "date").contains(subtype)
                    && Set.of("", "YYYY-MM-DD").contains(props.path("valueFormat").asString(""))
                    && !active(props.path("disabledDate")) ? "date" : "";
            case "radio", "select" -> !active(props.path("multiple")) && !active(props.path("remote")) ? "choice" : "";
            default -> "";
        };
        if (kind.isEmpty()) return null;
        var options = kind.equals("choice") ? options(rule.path("options")) : List.<Option>of();
        if (kind.equals("choice") && options.isEmpty()) return null;
        boolean required = active(rule.path("$required")) || rule.path("required").asBoolean(false);
        for (var check : rule.path("validate")) required |= check.path("required").asBoolean(false);
        int limit = Math.min(MAX_LENGTH, props.path("maxlength").asInt(MAX_LENGTH));
        return new Field(key, label, kind, required, options, limit,
                decimal(props.path("min")), decimal(props.path("max")), props.path("precision").asInt(8));
    }

    private static BigDecimal decimal(JsonNode n) {
        return n.isNumber() || n.isString() && NUMBER.matcher(n.asString()).matches()
                ? new BigDecimal(n.asString()) : null;
    }

    private static List<Option> options(JsonNode nodes) {
        if (!nodes.isArray() || nodes.size() > 40) return List.of();
        Map<String, Option> choices = new LinkedHashMap<>();
        var values = new HashSet<String>();
        for (var node : nodes) {
            if (active(node.path("disabled"))) continue;
            String label = node.path("label").asString("").strip();
            var value = node.path("value");
            if (label.isEmpty() || label.length() > 60 || choices.containsKey(label)
                    || !values.add(value.asString()) || active(node.path("children"))) return List.of();
            if (value.isString() && !value.asString().isBlank()) {
                choices.put(label, new Option(label, value.asString()));
            } else if (value.isIntegralNumber() && value.canConvertToInt()) {
                choices.put(label, new Option(label, value.asInt()));
            } else return List.of();
        }
        return List.copyOf(choices.values());
    }
}
