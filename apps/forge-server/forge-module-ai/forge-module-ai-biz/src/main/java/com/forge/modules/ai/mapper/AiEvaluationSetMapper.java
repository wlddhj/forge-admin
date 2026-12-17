package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.agent.Evaluation.Destination;
import com.forge.modules.ai.entity.AiEvaluationSet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** AI 评测集不可变修订，所有查询和写入都限定当前业务租户。 */
@Mapper
public interface AiEvaluationSetMapper extends BaseMapper<AiEvaluationSet> {
    /** 仅返回本租户同场景有余量的最新版本摘要。 */
    List<Destination> destinations(@Param("tenant") long tenant, @Param("scenario") String scenario);
}
