package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiSkillVersion;
import org.apache.ibatis.annotations.Mapper;

/** 平台技能的不可变发布版本持久层。 */
@Mapper
public interface AiSkillVersionMapper extends BaseMapper<AiSkillVersion> {
}
