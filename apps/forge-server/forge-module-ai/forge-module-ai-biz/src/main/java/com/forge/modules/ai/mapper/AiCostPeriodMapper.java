package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiCostPeriod;
import org.apache.ibatis.annotations.Mapper;

/** AI 成本月度累计，按上海时间分月。 */
@Mapper
public interface AiCostPeriodMapper extends BaseMapper<AiCostPeriod> {}
