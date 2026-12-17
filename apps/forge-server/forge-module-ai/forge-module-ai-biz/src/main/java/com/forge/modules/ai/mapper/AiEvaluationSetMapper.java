package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiEvaluationSet;
import org.apache.ibatis.annotations.Mapper;

/** AI 评测集不可变修订，所有查询和写入都限定当前业务租户。 */
@Mapper
public interface AiEvaluationSetMapper extends BaseMapper<AiEvaluationSet> {}
