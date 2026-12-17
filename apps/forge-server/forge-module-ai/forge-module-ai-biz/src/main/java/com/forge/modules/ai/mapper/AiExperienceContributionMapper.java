package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiExperienceContribution;
import org.apache.ibatis.annotations.Mapper;

/** 本人另行申请贡献的租户侧凭证，拒绝和撤回均为终态。 */
@Mapper
public interface AiExperienceContributionMapper extends BaseMapper<AiExperienceContribution> {
}
