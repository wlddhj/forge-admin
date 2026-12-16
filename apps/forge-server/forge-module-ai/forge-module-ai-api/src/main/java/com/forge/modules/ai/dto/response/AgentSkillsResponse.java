package com.forge.modules.ai.dto.response;

import java.util.List;

/** 配置抽屉的有序版本引用、可预览的内置技能目录和绑定数量上限。 */
public record AgentSkillsResponse(List<String> bindings, List<Skill> catalog, int limit) {

    /** ref 采用 code@version 形式。instructions 是实际注入的方法说明，展示时按纯文本处理。 */
    public record Skill(String ref, String name, String description, String instructions) {}
}
