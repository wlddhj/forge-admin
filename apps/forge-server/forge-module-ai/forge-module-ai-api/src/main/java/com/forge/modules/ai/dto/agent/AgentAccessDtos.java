package com.forge.modules.ai.dto.agent;

import com.forge.modules.ai.api.agent.AgentToolDefinition.Risk;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 工具授权与文档选择分别提交。租户、用户、工具风险和授权上限均由服务端确定。 */
public final class AgentAccessDtos {
    private AgentAccessDtos() {}

    /** 兼容业务配置只知道工具编码，不声明可信的业务参数。 */
    public record Candidate(String code, String title, Risk risk, boolean requiresApproval) {}

    /** revision 为零时沿用原入口候选范围，首次保存后只开放明确选中的编码。 */
    public record Policy(int revision, List<Candidate> candidates, List<String> codes) {}

    /** 传入读取时的版本和完整白名单，空数组关闭全部工具。 */
    public record ToolUpdate(@NotNull @Min(0) Integer revision,
                             @NotNull @Size(max = 256) List<@NotNull @Pattern(regexp = "[a-zA-Z0-9_-]{1,64}") String> codes) {}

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
