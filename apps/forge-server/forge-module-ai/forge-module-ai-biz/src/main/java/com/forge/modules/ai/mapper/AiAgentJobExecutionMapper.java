package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.agent.JobExecution;
import com.forge.modules.ai.entity.AiAgentJobExecution;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 通用任务执行流水。跨租户扫描只允许读取路由编号和截止时间。 */
@Mapper
public interface AiAgentJobExecutionMapper extends BaseMapper<AiAgentJobExecution> {
    /** 全局捞取可领取或待超时收尾的记录，写操作必须回到业务租户。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentJobExecution> pending(@Param("now") LocalDateTime now);

    /** 限定租户和任务，跨页判断重试资格。审批接手后只投影原运行状态与时间。 */
    Page<JobExecution> history(Page<JobExecution> page, @Param("tenant") long tenant, @Param("job") long job);
}
