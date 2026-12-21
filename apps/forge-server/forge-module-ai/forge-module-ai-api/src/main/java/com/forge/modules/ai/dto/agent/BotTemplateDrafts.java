package com.forge.modules.ai.dto.agent;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.forge.modules.ai.api.agent.BotTemplate.DraftProfile;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/** 自动化中心的租户草稿协议。来源由服务端决定，草稿编号不能用于建岗。 */
public final class BotTemplateDrafts {
    private BotTemplateDrafts() {}

    /** code 为内置来源编码，profile 给出本次有权配置的查询边界。 */
    public record Source(String code, String name, DraftProfile profile) {}

    /** 列表省略分析正文。revision 仅供防止并发覆盖或误删。 */
    public record Summary(long id, String name, String description, String sourceCode, int revision,
                          LocalDateTime updateTime) {}

    /** 同时返回可选来源，草稿为空时也可以从来源创建。 */
    public record Page(List<Source> sources, List<Summary> list, long total) {}

    /**
     * 本地排名使用 topN，关注和严重阈值以件为单位，均为严格超过，同时设置或同时留空。
     * GitHub 仅选择列表工具，不填写排名或阈值。标题可留空，概况、明细和建议至少选一项。
     */
    public record Rules(@Min(1) Integer topN, @Min(1) @Max(999999) Integer attention,
                        @Min(1) @Max(1000000) Integer critical,
                        @NotNull @Size(max = 3) List<@NotBlank @Size(max = 50) String> tools,
                        @NotBlank(message = "分析要求不能为空") @Size(max = 500) String focus,
                        @NotNull @Size(max = 80) String title, @NotNull Boolean overview,
                        @NotNull Boolean details, @NotNull Boolean advice) {
        /** 即使全局容忍额外属性，也不接受自定义执行参数。 */
        @JsonAnySetter
        public void reject(String key, Object value) { throw new IllegalArgumentException("不支持的规则字段"); }
    }

    /** 新建和另存副本的 revision 为 0。编辑使用详情中的修订号，不接收租户、身份或发布参数。 */
    public record Save(@NotBlank(message = "模板名称不能为空") @Size(max = 80) String name,
                       @NotNull @Size(max = 300) String description,
                       @NotBlank @Size(max = 50) String sourceCode,
                       @Valid @NotNull Rules rules, @NotNull @Min(0) Integer revision) {
        /** 严格限定持久化协议，防止误以为静默忽略的参数会生效。 */
        @JsonAnySetter
        public void reject(String key, Object value) { throw new IllegalArgumentException("不支持的模板字段"); }
    }
}
