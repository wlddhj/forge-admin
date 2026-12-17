package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiAgentApprovalResume;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 持久化审批恢复队列。 */
@Mapper
public interface AiAgentApprovalResumeMapper extends BaseMapper<AiAgentApprovalResume> {
    /** 恢复队列续租成功后，心跳存于原运行，队列结算删除后仍可查询。 */
    int markHeartbeat(@Param("run") long run, @Param("tenant") long tenant);

    /** 跨租户扫描只返回队列编号和租户，执行必须切回记录自己的租户。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentApprovalResume> findRunnable();
}
