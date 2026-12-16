package com.forge.modules.ai.dto.skill;

import com.forge.modules.ai.dto.response.AgentSkillsResponse.Skill;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Predicate;

import static java.util.regex.Pattern.compile;

/** 平台和租户技能中心的接口契约。修订号保护工作稿，并与已发布版本号分开。 */
public final class SkillDtos {
    private SkillDtos() {}

    private static final Predicate<String> UNSUPPORTED = compile(
            "[\\p{Cc}&&[^\\n\\t]]|\\$\\{|#\\{|\\{\\{|<%|</?[a-zA-Z!]|!\\[|\\]\\s*\\(|(?i:javascript:|data:|file:|https?://)").asPredicate();

    /** 仅接收脱敏后的技能需求，模型、工具和租户均由服务端确定。 */
    public record Generate(@NotBlank(message = "技能需求不能为空")
                           @Size(max = 1000, message = "技能需求不能超过 1000 个字符") String goal) {}

    /** 预览和保存共用的纯文本内容。AI 建议按步骤编号换行，人工编辑保留原排版。 */
    public record Content(String code, String name, String description, String instructions) {
        public Content {
            name = name.strip();
            description = description.strip();
            instructions = instructions.replace("\r\n", "\n").strip();
        }

        /** 在模型结果验收和持久化时执行同一套文本限制，保留编码另由技能目录校验。 */
        public boolean supported() {
            return code.matches("[a-z][a-z0-9-]{1,47}") && !name.isBlank() && name.length() <= 80
                    && !description.isBlank() && description.length() <= 240
                    && !instructions.isBlank() && instructions.length() <= 800
                    && !UNSUPPORTED.test(name + "\n" + description + "\n" + instructions)
                    && !name.contains("\n") && !name.contains("【") && !name.contains("】");
        }
    }

    /** 仅接收受限的文本内容。创建时 revision 为零，后续编辑必须提供当前修订号。 */
    public record Draft(@NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{1,47}", message = "编码须为小写字母开头的 2 至 48 位小写字母、数字或连字符") String code,
                        @NotBlank @Size(max = 80) String name, @NotBlank @Size(max = 240) String description,
                        @NotBlank @Size(max = 800) String instructions, @NotNull @Min(0) Integer revision) {}

    /** 试跑、送审和发布使用调用方最近读到的修订号。 */
    public record Revision(@NotNull @Min(1) Integer revision) {}

    /** 送审后绑定具体指纹，审核意见同时记录人工评测结论。 */
    public record Review(@NotNull @Min(1) Integer revision, @NotBlank String fingerprint,
                         @NotNull Boolean approve, @NotBlank @Size(max = 500) String comment) {}

    /** 仅对指定不可变版本操作，操作者须确认最新影响清单。 */
    public record Retirement(@NotBlank @Size(max = 500) String reason, @NotBlank String impactHash) {}

    /** 工作稿列表仅返回目录元数据，正文和审核信息由详情接口提供。 */
    public record Item(Long id, String code, String name, String description, String state, int revision,
                       int latestVersion, LocalDateTime updateTime) {}

    /** 按更新时间倒序展示的平台技能分页。 */
    public record PageResult(List<Item> list, long total) {}

    /** 历史版本只读，退回旧版须显式改绑或复制到工作稿。 */
    public record Version(String ref, String name, String description, String instructions, String state,
                          String fingerprint, LocalDateTime createTime) {}

    /** 审计记录仅提供操作者、修订、指纹、版本和人工意见等元数据。 */
    public record Audit(String action, int revision, String ref, String fingerprint,
                        String comment, Long operatorId, LocalDateTime createTime) {}

    /** 工作稿与历史版本的受限预览，trial 仅对应当前内容。 */
    public record Detail(Item skill, String instructions, String fingerprint, Long authorId,
                         Long submitterId, Long reviewerId, boolean canReview, Trial trial,
                         List<Version> versions, List<Audit> history) {}

    /** 固定样例的安全投影。未提供用量时 token 值为空，时延单位为毫秒。 */
    public record Sample(String label, String input, String output, boolean valid, Integer inputTokens,
                         Integer outputTokens, int durationMs) {}

    /** 一次对照试跑固定一个模型和一组样例，工具轨迹始终为空。 */
    public record Trial(String fingerprint, String model, String baselineRef, List<Sample> baseline,
                        List<Sample> candidate, List<String> tools) {}

    /** 只暴露影响范围所需的 Agent 标识和名称。 */
    public record Binding(Long id, String code, String name) {}

    /** 不返回跨租户输入、业务资源或运行结果。 */
    public record InFlight(Long runId, String status) {}

    /** 停用或紧急撤回前的引用与在途运行清单，hash 随范围变化而失效。 */
    public record Impact(List<Binding> agents, List<InFlight> runs, String hash,
                         int tenantBindingCount, List<Target> targets) {}

    /** 团队编号为零代表独立 Agent，团队内 Agent 编号为零代表主管。 */
    public record Target(long teamId, long agentId) {}

    /** 仅平台授权入口接收目标租户。撤销只影响租户显式采用的该版本。 */
    public record Distribution(@NotNull @Min(1) Long tenantId, @NotNull Boolean granted) {}

    /** 平台管理员可见的已授权租户。 */
    public record Grantee(Long tenantId, String name) {}

    /** 租户绑定目录。独立 Agent 的 inherited 为真表示没有覆盖平台默认配置。 */
    public record Directory(boolean inherited, List<String> bindings,
                            List<Skill> catalog, int limit) {}

    /** 使用原有序版本及继承状态检查冲突。只允许独立 Agent 恢复平台默认。 */
    public record Selection(@NotNull Boolean expectedInherited, @NotNull @Size(max = 3) List<@NotBlank @Size(max = 80) String> expected,
                            @NotNull Boolean inherit, @NotNull @Size(max = 3) List<@NotBlank @Size(max = 80) String> bindings) {}
}
