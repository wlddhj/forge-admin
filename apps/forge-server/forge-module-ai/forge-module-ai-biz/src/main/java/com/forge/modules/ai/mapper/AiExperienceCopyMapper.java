package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiExperienceCopy;
import org.apache.ibatis.annotations.Mapper;

/** 租户授权后生成的独立平台副本，不记录租户、原运行、业务标识或租户技能。 */
@Mapper
public interface AiExperienceCopyMapper extends BaseMapper<AiExperienceCopy> {
}
