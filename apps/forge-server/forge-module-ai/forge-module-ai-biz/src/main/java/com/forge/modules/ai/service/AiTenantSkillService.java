package com.forge.modules.ai.service;

import com.forge.modules.ai.dto.skill.SkillDtos;

/** 租户技能的内部入口。经验来源不能由普通技能表单指定，也不能流向全局目录。 */
public interface AiTenantSkillService extends AiSkillService {
    /** 只能在采纳事务内创建，初始审计关联候选编号，不附带个人运行、验收人和业务原文。 */
    Long createFromExperience(SkillDtos.Draft draft, long candidateId);
}
