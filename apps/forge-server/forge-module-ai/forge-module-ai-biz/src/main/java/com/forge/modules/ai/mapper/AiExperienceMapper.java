package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiExperience;
import org.apache.ibatis.annotations.Mapper;

/** 经验候选仅通过当前租户读写，来源运行和技能均不跨租户关联。 */
@Mapper
public interface AiExperienceMapper extends BaseMapper<AiExperience> {
}
