package com.forge.modules.ai.dto.agent;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.util.List;

/** 个人助手只保存显式选择，接口不接收账号、租户、业务权限或个性化正文。 */
public final class AssistantDtos {
    private AssistantDtos() {}

    /** 当前可用的模型、单 Agent 或团队。键由类型和稳定主键组成，同名和同编号目标不会互相替代。 */
    public record Target(String key, String name) {}

    /** 存储投影。首次读取两个版本均为零，只有重置才递增 methodEpoch。 */
    public record Setting(String targetKey, int revision, int methodEpoch) {}

    /** 失权时仅提示重选，不泄露失效目标的名称和编号。没有记忆使用权时 memory 为空。 */
    public record Profile(String targetKey, boolean unavailable, int revision, int methodEpoch,
                          List<Target> targets, MemoryDtos.Setting memory) {}

    /** targetKey 为空表示取消默认目标，保持方法和记忆设置不变。 */
    public record Change(@Pattern(regexp = "(model|agent|team):[1-9][0-9]{0,18}") String targetKey,
                         @NotNull @Min(0) Integer revision) {}

    /** 同时核对助手和记忆的版本，没有记忆使用权限时不修改该设置。 */
    public record Reset(@NotNull @Min(0) Integer revision, @Min(0) Integer memoryRevision) {}

    /** 显式附加在单次交互请求上，禁止定时任务和业务执行使用。 */
    public record Selection(@NotNull @Positive Long methodId, @NotNull @Min(0) Integer methodEpoch) {}

    /** 只读有效引用，正文不进入运行快照和引用表。 */
    public record Method(long id, String title, String instructions) {}

    /** 仅返回本轮选中且仍可见的原版本，不用修改后的内容替换旧版本。 */
    public record Reference(String scopeType, String content) {}

    /** 普通回复和交互运行使用不同坐标。列表为空表示没有仍可查看的参考内容。 */
    public record Turn(List<Reference> memories, Method method) {}
}
