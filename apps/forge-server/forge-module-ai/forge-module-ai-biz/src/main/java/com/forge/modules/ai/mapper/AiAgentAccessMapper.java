package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiAgentAccess;
import org.apache.ibatis.annotations.Mapper;

/** 读写租户的工具策略与用户知识库。 */
@Mapper
public interface AiAgentAccessMapper extends BaseMapper<AiAgentAccess> {
}
