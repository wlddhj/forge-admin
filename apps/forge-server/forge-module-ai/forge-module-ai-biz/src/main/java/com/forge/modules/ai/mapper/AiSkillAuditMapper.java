package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiSkillAudit;
import org.apache.ibatis.annotations.Mapper;

/** 平台技能操作及审核记录持久层。 */
@Mapper
public interface AiSkillAuditMapper extends BaseMapper<AiSkillAudit> {
}
