package com.forge.modules.demo.dto;

import com.forge.framework.web.config.JacksonConfig;
import com.forge.modules.demo.entity.BizProject;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用管理端实际的 JSON 配置验证日期、日期时间和整数的输入输出约定。 */
class ProjectFieldsTest {
    private final JsonMapper mapper;

    ProjectFieldsTest() {
        var builder = JsonMapper.builder();
        new JacksonConfig().forgeJacksonCustomizer().customize(builder);
        mapper = builder.build();
    }

    @Test
    void preservesCalendarDateOpeningDateTimeAndZero() {
        LocalDateTime opening = LocalDateTime.of(2028, 3, 15, 9, 30, 45);
        long seconds = opening.atZone(ZoneId.systemDefault()).toEpochSecond();
        var input = mapper.readValue("""
                {"projectName":"立项","projectDate":"2028-02-29","bidOpeningTime":%d,"bidderCount":0}
                """.formatted(seconds), ProjectSubmitRequest.class);
        assertEquals(LocalDate.of(2028, 2, 29), input.getProjectDate());
        assertEquals(opening, input.getBidOpeningTime());
        assertEquals(0, input.getBidderCount());

        BizProject project = new BizProject();
        project.setProjectDate(input.getProjectDate());
        project.setBidOpeningTime(input.getBidOpeningTime());
        project.setBidderCount(input.getBidderCount());
        var json = mapper.valueToTree(ProjectResponse.from(project, null));
        assertEquals("2028-02-29", json.get("projectDate").asString());
        assertEquals(seconds, json.get("bidOpeningTime").asLong());
        assertEquals(0, json.get("bidderCount").asInt());
    }

    @Test
    void acceptsMissingFieldsAndRejectsNegativeFractionalOrOverflowCounts() {
        var input = mapper.readValue("""
                {"projectName":"旧表单"}
                """, ProjectSubmitRequest.class);
        assertNull(input.getProjectDate());
        assertNull(input.getBidOpeningTime());
        assertNull(input.getBidderCount());
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(input).isEmpty());
            input.setBidderCount(-1);
            assertEquals("bidderCount", validator.validate(input).iterator().next().getPropertyPath().toString());
        }
        assertThrows(JacksonException.class, () -> mapper.readValue("{\"bidderCount\":1.5}", ProjectSubmitRequest.class));
        assertThrows(JacksonException.class, () -> mapper.readValue("{\"bidderCount\":2147483648}", ProjectSubmitRequest.class));
    }
}
