package com.forge.modules.ai.agent.memory;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.api.model.AiTextResult;
import com.forge.modules.ai.dto.agent.MemoryDtos.Suggestion;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用固定模型输出覆盖提取边界，不向外部服务发送对话。 */
class PreferenceExtractorTest {
    private AiTextResult result(String json) {
        return new AiTextResult(AiTextResult.Status.SUCCESS, json, 1L, "model", "test", 1, 1, null);
    }

    @Test
    void limitsAndMasksTheTwoTextFieldsBeforeGeneration() {
        var extractor = new PreferenceExtractor(request -> {
            assertEquals(Duration.ofSeconds(20), request.timeout());
            assertTrue(request.fallbackModels().isEmpty());
            assertTrue(request.input().contains("查看网站"));
            assertTrue(request.input().contains("回答"));
            assertFalse(request.input().contains("example.com"));
            assertFalse(request.input().contains("12345678901"));
            assertFalse(request.input().contains("secret_value"));
            assertFalse(request.input().contains("超出范围"));
            return result("{\"content\":\"先给结论\",\"keyword\":\"\"}");
        });
        var draft = extractor.extract("查看网站 https://example.com?token=value 12345678901" + "问".repeat(400) + "超出范围",
                "回答 me@example.com 密码：secret_value " + "答".repeat(2000) + "超出范围");
        assertEquals(new Suggestion("先给结论", ""), draft);
    }

    @Test
    void noPreferenceLeavesAnEmptyFormAndMissingInputDoesNotCallTheModel() {
        var empty = new Suggestion("", "");
        var extractor = new PreferenceExtractor(request -> result("{\"content\":\"\",\"keyword\":\"\"}"));
        assertEquals(empty, extractor.extract("谢谢", "不客气"));
        var unused = new PreferenceExtractor(request -> { throw new AssertionError("缺少问答时不能调用模型"); });
        assertEquals(empty, unused.extract(null, "回答"));
        assertEquals(empty, unused.extract("问题", " "));
    }

    @Test
    void rejectsMalformedOrSensitiveOutputWithoutReturningModelText() {
        for (String text : List.of("模型原文", "{\"content\":\"少字段\"}",
                "{\"content\":\"不可确认\",\"keyword\":\"\",\"confirmed\":true}",
                "{\"content\":\"\",\"keyword\":\"无内容\"}",
                "{\"content\":\"" + "长".repeat(201) + "\",\"keyword\":\"\"}",
                "{\"content\":\"偏好\",\"keyword\":\"" + "长".repeat(41) + "\"}",
                "{\"content\":\"偏好\",\"keyword\":\"a@example.com\"}",
                "{\"content\":\"查看 https://example.com\",\"keyword\":\"网站\"}")) {
            var extractor = new PreferenceExtractor(request -> result(text));
            var error = assertThrows(BusinessException.class, () -> extractor.extract("问题", "回答"));
            assertFalse(error.getMessage().contains(text));
        }
        var failed = new PreferenceExtractor(request -> new AiTextResult(AiTextResult.Status.TIMEOUT, null, null,
                null, null, null, null, "上游原文"));
        var error = assertThrows(BusinessException.class, () -> failed.extract("问题", "回答"));
        assertFalse(error.getMessage().contains("上游原文"));
    }
}
