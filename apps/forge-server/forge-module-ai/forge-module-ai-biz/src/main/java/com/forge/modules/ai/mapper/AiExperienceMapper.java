package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.skill.ExperienceDtos.Statistics;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Score;
import com.forge.modules.ai.dto.skill.ExperiencePlus.Usage;
import com.forge.modules.ai.entity.AiEvaluationBatch;
import com.forge.modules.ai.entity.AiExperience;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 经验候选仅通过当前租户读写，来源运行和技能均不跨租户关联。 */
@Mapper
public interface AiExperienceMapper extends BaseMapper<AiExperience> {
    /** 一次统计租户内未删除的候选。userId 仅用于计算可审阅数，两个编号均取自登录上下文。 */
    Statistics statistics(@Param("tenantId") long tenantId, @Param("userId") long userId);

    /** 按租户和精确版本引用汇总已发出的运行调用，排除离线评测。 */
    List<Usage> usage(@Param("tenantId") long tenantId, @Param("code") String code);

    /** 只取当前租户已完成的技能对照计划，服务层还要复核候选侧固定引用。 */
    List<AiEvaluationBatch> evaluated(@Param("tenantId") long tenantId, @Param("code") String code);

    /** 只汇总成对自动判定，不读取模型输出、裁判意见或样本正文。 */
    List<Score> scores(@Param("tenantId") long tenantId, @Param("batches") List<Long> batches);

    /** 授权事务内锁定仍有效的原始发布版，停用和授权按同一版本行串行。 */
    Long lockVersion(@Param("tenantId") long tenantId, @Param("ref") String ref, @Param("hash") String hash);
}
