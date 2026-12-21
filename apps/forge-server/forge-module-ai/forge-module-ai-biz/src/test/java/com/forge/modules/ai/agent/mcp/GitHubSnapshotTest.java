package com.forge.modules.ai.agent.mcp;

import com.forge.modules.ai.api.agent.McpBotTemplate.Item;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 仅使用本地列表样本，确保分页、空结果和无效响应不会混淆。 */
class GitHubSnapshotTest {
    @Test
    void projectsOnlyFirstReferenceAndOneLineOfTitle() {
        var pr = GitHubSnapshot.read("list_pull_requests", """
                {"data":{"pullRequests":{"nodes":[{"number":42,"title":"改动","body":"外部正文"}]}}}
                """);
        assertEquals(new Item("list_pull_requests", "#42", "改动"), pr);
        String sha = "a".repeat(40);
        var commit = GitHubSnapshot.read("list_commits", """
                [{"sha":"%s","commit":{"message":"更新依赖\\n不可展示","author":{"name":"个人姓名"}}}]
                """.formatted(sha));
        assertEquals(new Item("list_commits", sha, "更新依赖"), commit);
        assertNull(GitHubSnapshot.read("list_issues", "{\"issues\":[]}").reference());
    }

    @Test
    void rejectsUnsupportedWrappersAndPartialSamples() {
        for (var text : List.of("null", "{}", "not-json", "{\"issues\":1}", "[{\"number\":0}]",
                "[{\"number\":1},{\"number\":2}]", "{\"issues\":[],\"items\":[]}", "[]…（结果已截断）")) {
            assertThrows(McpFailure.class, () -> GitHubSnapshot.read("list_issues", text), text);
        }
        assertThrows(McpFailure.class, () -> GitHubSnapshot.read("list_commits", "[{\"sha\":\"bad\"}]"));
        assertThrows(McpFailure.class, () -> GitHubSnapshot.read("issue_read", "[]"));
    }
}
