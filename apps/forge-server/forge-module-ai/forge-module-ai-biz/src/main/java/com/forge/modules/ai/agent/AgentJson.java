package com.forge.modules.ai.agent;

import org.springframework.ai.util.json.schema.JsonSchemaGenerator;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

import java.util.regex.Pattern;

/** Agent 结果和持久化命令使用稳定的 JSON 格式，与面向浏览器的长整型和日期转换独立。 */
public final class AgentJson {
    private static final Pattern JSON_CODE_BLOCK = Pattern.compile(
            "```(?:json)?[ \\t]*\\R(.*)\\R[ \\t]*```", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    private static final ClassValue<String> RESULT_SCHEMAS = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            return JsonSchemaGenerator.generateForType(type);
        }
    };

    private AgentJson() {}

    /** 根据业务结果类型派生最终答案的 JSON Schema，供两种决策协议共用。 */
    public static String resultSchema(Class<?> type) {
        return RESULT_SCHEMAS.get(type);
    }

    /** 接受纯 JSON 或独占整条模型回复的 JSON 代码块，内部仍须是一个符合业务类型的完整值。 */
    public static <T> T readResult(String value, Class<T> type) {
        var block = JSON_CODE_BLOCK.matcher(value.strip());
        return JSON.readValue(block.matches() ? block.group(1) : value, type);
    }

    /** 按声明的命令类型还原业务参数，命令的可空字段及领域校验由业务类型定义。 */
    public static <T> T readCommand(String value, Class<T> type) {
        return JSON.readerFor(type).without(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES).readValue(value);
    }

    /** 持久化数值候选人及待执行的命令快照。 */
    public static String write(Object value) {
        return JSON.writeValueAsString(value);
    }
}
