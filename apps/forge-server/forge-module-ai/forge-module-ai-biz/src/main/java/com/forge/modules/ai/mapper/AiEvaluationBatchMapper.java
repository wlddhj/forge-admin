package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import org.apache.ibatis.annotations.Mapper;

/** AI 对照评测批次及试点记录，所有查询和写入都限定当前业务租户。 */
@Mapper
public interface AiEvaluationBatchMapper extends BaseMapper<AiEvaluationBatch> {}
