package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiTenantSkillAudit;
import org.apache.ibatis.annotations.Mapper;

/** 当前租户的技能审核和操作记录，查询同时按所属租户过滤。 */
@Mapper
public interface AiTenantSkillAuditMapper extends BaseMapper<AiTenantSkillAudit> {
}
