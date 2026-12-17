package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.agent.Evaluation.PilotStats;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** AI 对照评测批次及试点记录，所有查询和写入都限定当前业务租户。 */
@Mapper
public interface AiEvaluationBatchMapper extends BaseMapper<AiEvaluationBatch> {
    /** 只向本租户已授权的报告提供试点汇总，不返回请求人、输入、步骤正文或运行编号。 */
    PilotStats pilotStats(@Param("tenant") long tenant, @Param("agent") long agent,
                          @Param("batch") long batch, @Param("model") long model);
}
