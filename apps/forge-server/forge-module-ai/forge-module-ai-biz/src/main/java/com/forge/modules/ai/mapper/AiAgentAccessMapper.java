package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiAgentAccess;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 读写租户的工具策略与用户知识库。 */
@Mapper
public interface AiAgentAccessMapper extends BaseMapper<AiAgentAccess> {
    /** 查找可复用的审批，必须同时有成功的工具步骤和已完成的原运行。未命中返回空。 */
    Long approvedTodo(@Param("tenant") long tenant, @Param("agent") long agent, @Param("user") long user,
                      @Param("conversation") long conversation, @Param("tool") String tool, @Param("scope") String scope);
}
