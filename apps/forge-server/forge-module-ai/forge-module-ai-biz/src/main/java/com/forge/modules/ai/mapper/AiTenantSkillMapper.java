package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiTenantSkill;
import org.apache.ibatis.annotations.Mapper;

/** 当前租户的技能工作稿，查询同时按所属租户过滤。 */
@Mapper
public interface AiTenantSkillMapper extends BaseMapper<AiTenantSkill> {
}
