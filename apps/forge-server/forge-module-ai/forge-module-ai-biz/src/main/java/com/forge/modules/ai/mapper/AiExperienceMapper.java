package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Statistics;
import com.forge.modules.ai.entity.AiExperience;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 经验候选仅通过当前租户读写，来源运行和技能均不跨租户关联。 */
@Mapper
public interface AiExperienceMapper extends BaseMapper<AiExperience> {
    /** 一次统计租户内未删除的候选。userId 仅用于计算可审阅数，两个编号均取自登录上下文。 */
    Statistics statistics(@Param("tenantId") long tenantId, @Param("userId") long userId);
}
