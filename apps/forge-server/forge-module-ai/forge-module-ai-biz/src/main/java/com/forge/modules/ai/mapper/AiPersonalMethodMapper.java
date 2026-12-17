package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiPersonalMethod;
import org.apache.ibatis.annotations.Mapper;

/** 本人确认保存的白名单步骤。与分享候选分别存储，删除或选用不触发分享。 */
@Mapper
public interface AiPersonalMethodMapper extends BaseMapper<AiPersonalMethod> {
}
