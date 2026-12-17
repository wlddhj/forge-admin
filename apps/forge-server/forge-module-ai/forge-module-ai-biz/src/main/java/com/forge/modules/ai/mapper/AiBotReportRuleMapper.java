package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiBotReportRule;
import org.apache.ibatis.annotations.Mapper;

/** 单岗规则。由岗位归属和行锁保护读取和覆盖。 */
@Mapper
public interface AiBotReportRuleMapper extends BaseMapper<AiBotReportRule> {}
