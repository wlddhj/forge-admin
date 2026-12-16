package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiSkill;
import org.apache.ibatis.annotations.Mapper;

/** 平台技能及当前工作稿持久层。 */
@Mapper
public interface AiSkillMapper extends BaseMapper<AiSkill> {
}
