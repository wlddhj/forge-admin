package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 应用中心仅交换导航元数据。调用方不能提交租户、账号、跳转地址或业务参数。 */
public final class ApplicationDtos {
    private ApplicationDtos() {}

    /** key 由类型和稳定标识组成，category 使用 ai_application_category 字典。 */
    public record Entry(String key, String category, String name, String description) {}

    /** 收藏按加入顺序，最近使用按访问时间倒序。两者仅包含 entries 中仍可访问的标识。 */
    public record Directory(List<Entry> entries, List<String> favorites, List<String> recent) {}

    /** 显式设置收藏状态，相同请求重放不改变顺序。 */
    public record Favorite(@NotBlank @Size(max = 100) String key, @NotNull Boolean favorite) {}

    /** 仅在原页面完成导航和目标校验后登记访问。 */
    public record Visit(@NotBlank @Size(max = 100) String key) {}
}
