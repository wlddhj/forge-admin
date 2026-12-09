package com.forge.integration;

import com.forge.modules.ai.agent.AgentJson;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Brief;
import com.forge.modules.contract.framework.ai.ContractTemplateDraftAgent.Draft;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.exc.MismatchedInputException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 校验合同起草对明确格式偏差的兼容，以及结构错误诊断的脱敏边界。 */
class ContractTemplateDraftResultTest {

    @Test
    void draftAcceptsSingleParagraphAndOmittedFieldDefinitions() {
        var draft = AgentJson.readResult("""
                {"$schema":"https://json-schema.org/draft/2020-12/schema",
                 "name":"采购合同","sections":[{"heading":"付款","paragraphs":"价款为{{price}}。"}]}
                """, Draft.class);
        var agent = new ContractTemplateDraftAgent();
        assertTrue(agent.verifyResult(new Brief(1L, "采购合同", "起草付款条款", null), draft, List.of()).accepted());
        assertEquals(List.of("价款为{{price}}。"), draft.sections().getFirst().paragraphs());
        var field = draft.toPreview().fieldDefs().getFirst();
        assertEquals("price", field.getKey());
        assertEquals("text", field.getType());
        assertTrue(field.getRequired());
    }

    @Test
    void draftAcceptsNullFieldDefinitionsAsEmpty() {
        var draft = AgentJson.readResult("""
                {"name":"采购合同","sections":[{"heading":"付款","paragraphs":["双方另约付款方式。"]}],"fields":null}
                """, Draft.class);
        assertTrue(draft.fields().isEmpty());
    }

    @Test
    void invalidParagraphTypeReportsFieldPathWithoutModelContent() {
        var error = assertThrows(MismatchedInputException.class, () -> AgentJson.readResult("""
                {"name":"采购合同","sections":[{"heading":"付款","paragraphs":{"value":"内部合同信息"}}],"fields":[]}
                """, Draft.class));
        String details = AgentJson.mismatchDetails(error, Draft.class);
        assertTrue(details.contains("path=$.sections[0].paragraphs"), details);
        assertTrue(details.contains("actualToken=START_OBJECT"), details);
        assertFalse(details.contains("内部合同信息"));
    }

    @Test
    void unknownKeysRemainInvalidAndAreMaskedInDiagnostics() {
        var error = assertThrows(MismatchedInputException.class, () -> AgentJson.readResult("""
                {"name":"采购合同","sections":[{"heading":"付款","paragraphs":["双方另约付款方式。"]}],
                 "fields":[],"客户姓名": "示例姓名"}
                """, Draft.class));
        String details = AgentJson.mismatchDetails(error, Draft.class);
        assertTrue(details.contains("path=$.*"), details);
        assertFalse(details.contains("客户姓名"));
        assertFalse(details.contains("示例姓名"));
    }
}
