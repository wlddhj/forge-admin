package com.forge.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.system.entity.SysTenant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 租户 Mapper
 *
 * @author standadmin
 */
@Mapper
public interface SysTenantMapper extends BaseMapper<SysTenant> {

    /**
     * 根据租户标识查询租户ID
     *
     * @param code 租户标识
     * @return 租户ID，未找到返回 null
     */
    Long selectIdByCode(@Param("code") String code);

    /**
     * 锁定操作租户行，串行化同一租户的部门写入。
     *
     * @param tenantId 已解析的操作租户
     * @return 可用租户 ID，不存在、停用或过期时为 null
     */
    Long lockForDepartmentWrite(@Param("tenantId") Long tenantId);
}
