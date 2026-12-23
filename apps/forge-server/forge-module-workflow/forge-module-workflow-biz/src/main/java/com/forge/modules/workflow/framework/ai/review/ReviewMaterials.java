package com.forge.modules.workflow.framework.ai.review;

import com.forge.common.exception.BusinessException;
import com.forge.modules.workflow.dto.bizview.WfBizViewField;
import com.forge.modules.workflow.entity.WfForm;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields;
import com.forge.modules.workflow.framework.ai.form.WorkflowFormFields.Field;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 从当前可读的表单或业务摘要构造逐项证据。审批界面和模型均不接收变量名、附件内容及业务对象。 */
public final class ReviewMaterials {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private static final Pattern PRIVATE = Pattern.compile(
            "密码|密钥|令牌|身份证|银行卡|账号|手机号|电话|邮箱|住址|password|secret|token|idcard|mobile|phone|email",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTACT = Pattern.compile("\\d{11,}|\\S+@\\S+\\.\\S+|https?://", Pattern.CASE_INSENSITIVE);
    private static final int MAX_LENGTH = 500;

    private ReviewMaterials() {}

    /** slot 从 1 开始，只在本次材料版本内有效。selectable 为 false 的字段不能发给模型。 */
    public record Material(int slot, String label, String value, boolean selectable) {}

    /** 仅供服务端核对，保留原始十进制精度和日期，不从展示字符串猜测字段类型。 */
    public record Item(Material material, boolean missing, boolean invalid, BigDecimal number, LocalDate day) {}

    /** 只按静态控件取值。选项翻译成原标签，附件仅看是否提交，不展开文件信息。 */
    public static List<Item> fromForm(WfForm form, String variableJson) {
        JsonNode values;
        try {
            values = JSON.readTree(variableJson == null || variableJson.isBlank() ? "{}" : variableJson);
            if (!values.isObject()) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) {
            throw new BusinessException("暂时无法读取申请材料，请手动核对表单");
        }
        var items = new ArrayList<Item>();
        for (Field field : WorkflowFormFields.readForReview(form).fields()) {
            if (sensitive(field.key()) || sensitive(field.label())) continue;
            JsonNode node = values.path(field.key());
            int slot = items.size() + 1;
            if ("attachment".equals(field.type())) {
                boolean provided = node.isArray() ? node.size() > 0
                        : (node.isString() || node.isNumber()) && !node.asString().isBlank();
                items.add(new Item(new Material(slot, field.label(), provided ? "已提供" : "未提供", false),
                        !provided && field.required(), false, null, null));
                continue;
            }
            String raw = node.isMissingNode() || node.isNull() ? "" : node.asString("").strip();
            boolean complex = node.isContainer() || node.isBoolean();
            boolean empty = !complex && raw.isEmpty();
            String value = complex ? "请查看原表单" : raw;
            if (!empty && !complex && "choice".equals(field.type())) {
                value = field.options().stream().filter(option -> option.value().toString().equals(raw))
                        .map(WorkflowFormFields.Option::label).findFirst().orElse("");
            }
            // 智能填表的截取上限不是原表单的文本校验规则。长备注允许查看节选，不能外发。
            Object parsed = complex ? null : "text".equals(field.type()) ? value : field.parse(value);
            boolean invalid = !empty && parsed == null;
            if ("choice".equals(field.type()) && invalid) value = "选项已失效";
            items.add(item(slot, field.label(), value, empty && field.required(), invalid,
                    parsed instanceof BigDecimal n ? n : null,
                    parsed != null && "date".equals(field.type()) ? LocalDate.parse(parsed.toString()) : null));
        }
        return List.copyOf(items);
    }

    /** 业务模块已经做了单据授权和字典翻译，只解析其明示的金额、数量和时间。 */
    public static List<Item> fromSummary(List<WfBizViewField> fields) {
        var items = new ArrayList<Item>();
        for (var field : fields) {
            String label = field.getLabel();
            if (label == null || label.isBlank() || label.length() > 80 || sensitive(label)) continue;
            String value = field.getValue() == null ? "" : field.getValue().strip();
            BigDecimal number = null;
            LocalDate day = null;
            boolean invalid = false;
            if (!value.isEmpty() && field.getFormat() != null) {
                try {
                    switch (field.getFormat()) {
                        case CNY, INTEGER -> {
                            if (!value.matches("-?\\d{1,24}(?:\\.\\d{1,8})?")) throw new NumberFormatException();
                            number = new BigDecimal(value);
                        }
                        case DATE -> day = LocalDate.parse(value);
                        case DATETIME -> {
                            var time = LocalDateTime.ofInstant(Instant.ofEpochSecond(Long.parseLong(value)),
                                    ZoneId.systemDefault());
                            day = time.toLocalDate();
                            value = time.toString().replace('T', ' ');
                        }
                        case TEXT -> { /* 保留业务侧展示值。 */ }
                    }
                } catch (DateTimeException | NumberFormatException unreadable) {
                    invalid = true;
                }
            }
            items.add(item(items.size() + 1, label, value, false, invalid, number, day));
        }
        return List.copyOf(items);
    }

    private static boolean sensitive(String name) {
        return PRIVATE.matcher(name).find();
    }

    private static Item item(int slot, String label, String value, boolean missing, boolean invalid,
                             BigDecimal number, LocalDate day) {
        boolean longText = value.length() > MAX_LENGTH;
        String display = longText ? value.substring(0, MAX_LENGTH) + "…" : value;
        boolean selectable = !invalid && !longText && !value.isBlank() && !CONTACT.matcher(value).find();
        return new Item(new Material(slot, label, display, selectable), missing, invalid, number, day);
    }
}
