package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiEvaluationItem;
import org.apache.ibatis.annotations.Mapper;

/** AI 评测单侧结果和人工复核，所有查询和写入都限定当前业务租户。 */
@Mapper
public interface AiEvaluationItemMapper extends BaseMapper<AiEvaluationItem> {}
