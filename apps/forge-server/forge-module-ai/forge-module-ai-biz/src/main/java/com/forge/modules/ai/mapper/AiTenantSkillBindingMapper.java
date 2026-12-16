package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiTenantSkillBinding;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 单 Agent、团队主管与专家的租户独立绑定。 */
@Mapper
public interface AiTenantSkillBindingMapper extends BaseMapper<AiTenantSkillBinding> {
    /** 平台版本下线前跨租户核验影响范围，仅查询包含该精确引用的绑定记录编号。 */
    @InterceptorIgnore(tenantLine = "true")
    List<Long> findPlatformBindingIds(@Param("ref") String ref);
}
