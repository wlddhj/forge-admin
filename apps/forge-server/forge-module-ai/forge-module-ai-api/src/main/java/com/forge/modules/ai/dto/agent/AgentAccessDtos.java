package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.api.agent.AgentToolDefinition.Risk;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** 工具授权与文档选择分别提交。租户、用户、工具风险和授权上限均由服务端确定。 */
public final class AgentAccessDtos {
    private AgentAccessDtos() {}

    /** 风险和原始审批声明只读。可选策略按平台默认值在前排序，禁用工具通过移出 codes 表达。 */
    public record Candidate(String code, String title, Risk risk, boolean requiresApproval,
                            List<String> approvalOptions) {}

    /** 未配置时继承入口原有工具，MCP 始终需要明确勾选。保存后只开放选中的编码。 */
    public record Policy(int revision, List<Candidate> candidates, List<String> codes, Map<String, String> approvals) {}

    /** 提交完整白名单及每个已选工具的策略。旧客户端省略 approvals 时保留既有策略，新选工具使用平台默认。 */
    public record ToolUpdate(@NotNull @Min(0) Integer revision,
                             @NotNull @Size(max = 256) List<@NotNull @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String> codes,
                             @Size(max = 256) Map<@Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String,
                                     @NotNull @Size(max = 16) String> approvals) {
        /** 保留只更新白名单的内部调用。 */
        public ToolUpdate(Integer revision, List<String> codes) {
            this(revision, codes, null);
        }
    }

    /** 仅返回本人已完成文档的编号和文件名。 */
    public record Document(Long id, String fileName) {}

    /** 来自指定运行步骤的已核验片段，仅供原发起人查看。 */
    public record Excerpt(String citation, String fileName, String matchedField, String snippet) {}

    /** 无效绑定仅显示数量，保存会清理它们。toolsEnabled 只代表租户工具策略。 */
    public record Knowledge(int revision, List<Document> documents, int unavailable, boolean toolsEnabled) {}

    /** 最多选择 50 篇，未配置的版本为零，空数组立即解绑。 */
    public record KnowledgeUpdate(@NotNull @Min(0) Integer revision,
                                  @NotNull @Size(max = 50) List<@NotNull @Positive Long> documentIds) {}
}
