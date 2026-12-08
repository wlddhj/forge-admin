package com.forge.modules.ai.agent.tools;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.team.TeamToolMode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 覆盖历史配置与显式禁用在持久化及运行时的不同语义。 */
class TeamToolPolicyTest {

    @Test
    void preservesLegacyInheritanceAndExplicitDenial() {
        assertNull(TeamToolPolicy.read(null).filter());
        assertNull(TeamToolPolicy.read("").filter());
        assertNull(TeamToolPolicy.read("[]").filter());

        var disabled = TeamToolPolicy.fromRequest(TeamToolMode.NONE, List.of());
        assertEquals(disabled, TeamToolPolicy.read(disabled.write()));
        assertEquals(List.of(), disabled.filter());

        var selected = TeamToolPolicy.read("[\"document_search\"]");
        assertEquals(TeamToolMode.SELECTED, selected.mode());
        assertEquals(List.of("document_search"), selected.filter());
        assertEquals(selected, TeamToolPolicy.read(selected.write()));
    }

    @Test
    void rejectsDamagedPoliciesInsteadOfInheriting() {
        for (String invalid : List.of("[1]", "null", "{\"mode\":\"INHERIT\"}", "[] true",
                "[\"\"]", "[\"doc\",\"doc\"]", "{")) {
            assertThrows(BusinessException.class, () -> TeamToolPolicy.read(invalid));
        }
        assertThrows(BusinessException.class, () -> TeamToolPolicy.fromRequest(TeamToolMode.SELECTED, List.of()));
        assertThrows(BusinessException.class, () -> TeamToolPolicy.fromRequest(TeamToolMode.NONE, List.of("sql_query")));
    }
}
