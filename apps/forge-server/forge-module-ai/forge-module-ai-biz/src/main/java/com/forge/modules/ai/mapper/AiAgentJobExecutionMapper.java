package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.agent.JobExecution;
import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import com.forge.modules.ai.dto.agent.JobExecution.RunLink;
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

    /** 仅查询有效任务关联，禁止把无登录用户的其他运行视为公共数据。 */
    List<RunLink> readableRuns(@Param("reader") Reader reader, @Param("ids") List<Long> ids);

    /** 限定租户和任务，跨页判断重试资格。运行编号的可读性与详情使用同一授权条件。 */
    Page<JobExecution> history(Page<JobExecution> page, @Param("reader") Reader reader, @Param("job") long job);
}
