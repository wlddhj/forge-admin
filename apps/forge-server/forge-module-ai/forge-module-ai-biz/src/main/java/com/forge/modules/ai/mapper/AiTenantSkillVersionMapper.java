package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiTenantSkillVersion;
import org.apache.ibatis.annotations.Mapper;

/** 当前租户的技能不可变版本，查询同时按所属租户过滤。 */
@Mapper
public interface AiTenantSkillVersionMapper extends BaseMapper<AiTenantSkillVersion> {
}
