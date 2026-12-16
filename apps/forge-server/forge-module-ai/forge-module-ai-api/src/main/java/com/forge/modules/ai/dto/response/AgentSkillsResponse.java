package com.forge.modules.ai.dto.response;

import java.util.List;

/** 配置抽屉的有序引用、内置及已发布的平台技能目录和绑定数量上限。 */
public record AgentSkillsResponse(List<String> bindings, List<Skill> catalog, int limit) {

    /** ref 采用 code@version 形式。instructions 仅按纯文本展示，缺少平台查询权限时平台正文为空。 */
    public record Skill(String ref, String name, String description, String instructions) {}
}
