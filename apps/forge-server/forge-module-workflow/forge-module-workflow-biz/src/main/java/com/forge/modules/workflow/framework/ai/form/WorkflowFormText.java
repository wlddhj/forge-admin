package com.forge.modules.workflow.framework.ai.form;

import com.forge.modules.workflow.framework.ai.form.WorkflowFormAgent.Facts;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields.Field;

import java.util.regex.Pattern;

/** 对模型漏摘或截短的文本做保守补充，只返回本次说明中的连续原文。 */
final class WorkflowFormText {
    // 仅在首句是简短事项、紧接项目金额或预算时，把该事项作为未显式标注的项目名。
    private static final Pattern TITLE = Pattern.compile(
            "^\\s*([\\p{IsHan}A-Za-z0-9·()（） -]{1,48}(?:采购|建设|改造|升级|维护|开发|工程|项目))"
                    + "\\s*[,，;；。\\n]\\s*项目(?:金额|预算|总额)");
    private static final Pattern NOTE = Pattern.compile(
            "[,，;；。\\n]\\s*((?:请|麻烦)?(?:尽快|尽早|加急|优先|及时|抓紧)(?:处理|办理|安排|完成))\\s*[。.!！]?\\s*$");

    private WorkflowFormText() {}

    /** 只补唯一授权的同名文本字段。明确写出标签时优先取其值，未填、重复或不确定的内容留给本人。 */
    static String missing(Facts facts, Field field) {
        if (!field.type().equals("text")) return null;
        Pattern implicit = switch (field.label()) {
            case "项目名称" -> TITLE;
            case "备注" -> NOTE;
            default -> null;
        };
        if (implicit == null || facts.fields().stream().filter(f -> field.label().equals(f.label())).count() != 1) return null;
        String text = facts.text();
        String label = field.label();
        if (text.indexOf(label) != text.lastIndexOf(label)) return null;
        var match = text.contains(label)
                ? Pattern.compile("(?:^|[,，;；。\\n])\\h*" + Pattern.quote(label) + "\\h*[:：=为是]\\h*([^,，;；。\\n]+)").matcher(text)
                : implicit.matcher(text);
        if (!match.find()) return null;
        String quote = match.group(1).strip();
        if (quote.isEmpty() || quote.matches(".*(?:未定|待定|暂无|不确定|未提供|无需|不要|取消|或).*")) return null;
        return quote;
    }

    /** 只延长唯一命中的部门原文，不推断组织名称，也不把相邻的人名一并取出。 */
    static String completeDepartment(String text, String quote) {
        int start = text.indexOf(quote);
        if (start < 0 || start != text.lastIndexOf(quote) || quote.endsWith("部门")) return quote;
        int end = start + quote.length();
        if (text.startsWith("部门", end)) return text.substring(start, end + 2);
        if (text.startsWith("部", end) || quote.endsWith("部") && text.startsWith("门", end)) {
            return text.substring(start, end + 1);
        }
        return quote;
    }
}
