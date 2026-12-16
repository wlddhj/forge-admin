package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiSkillGrant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 平台版本的定向授权。每次操作保留记录，撤销后不能再使用原授权。 */
@Mapper
public interface AiSkillGrantMapper extends BaseMapper<AiSkillGrant> {
    /** 仅平台分发页查询该版本的有效授权，不读取任何租户私有数据。 */
    @InterceptorIgnore(tenantLine = "true")
    List<Long> grantedTenants(@Param("ref") String ref);
}
