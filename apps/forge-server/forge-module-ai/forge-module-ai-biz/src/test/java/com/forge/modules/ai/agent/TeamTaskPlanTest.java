package com.forge.modules.ai.agent;

import com.forge.common.exception.BusinessException;
import com.forge.modules.ai.dto.team.TeamTaskRule;
import com.forge.modules.ai.entity.AiAgentTeam;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 团队保存和运行加载共用的分工约束。 */
class TeamTaskPlanTest {
    private static TeamTaskRule rule(long id, Long... sources) {
        return new TeamTaskRule(id, " 交付要求 ", List.of(sources));
    }

    @Test
    void onlyCompleteAcyclicPlansWithEnoughRoundsAreAccepted() {
        var members = List.of(1L, 2L, 3L);
        var chain = List.of(rule(3, 2L), rule(2, 1L), rule(1));
        var plan = TeamTaskPlan.validate(chain, members, 4);
        assertEquals("交付要求", plan.rule(2L).deliverable());
        assertThrows(BusinessException.class, () -> TeamTaskPlan.validate(chain, members, 3));
        for (var bad : List.of(rule(3, 3L), rule(4), rule(2), rule(3, 9L), rule(3, 1L, 1L),
                new TeamTaskRule(3L, " ", List.of()), new TeamTaskRule(3L, "x\ny", List.of()),
                new TeamTaskRule(3L, "x".repeat(101), List.of()), new TeamTaskRule(3L, "要求", null))) {
            assertThrows(BusinessException.class, () -> TeamTaskPlan.validate(
                    List.of(rule(1), rule(2), bad), members, 4));
        }
        assertThrows(BusinessException.class, () -> TeamTaskPlan.validate(List.of(rule(1)), members, 4));
        assertThrows(BusinessException.class, () -> TeamTaskPlan.validate(
                List.of(rule(1, 3L), rule(2, 1L), rule(3, 2L)), members, 5));
    }

    @Test
    void corruptConfigurationNeverSilentlyDisablesHandoff() {
        var team = new AiAgentTeam();
        assertEquals(TeamTaskPlan.OFF, TeamTaskPlan.read(team));
        for (String invalid : List.of("null", "{}", "[]", "{\"rules\":[null]}", "{\"rules\":[],\"raw\":1}")) {
            team.setTaskPlan(invalid);
            assertThrows(BusinessException.class, () -> TeamTaskPlan.read(team));
        }
    }
}
