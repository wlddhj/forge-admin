package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.TaskCenter.Access;
import com.forge.modules.ai.dto.agent.TaskCenter.BusinessScope;
import com.forge.modules.ai.dto.agent.TaskCenter.Counts;
import com.forge.modules.ai.dto.agent.TaskCenter.Query;
import com.forge.modules.ai.dto.agent.TaskCenter.Row;
import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 任务中心跨来源的只读查询。所有分支在库内鉴权、过滤，最后统一排序分页。 */
@Mapper
public interface TaskCenterMapper {
    /** 只读取本人任务去重后的业务范围供定义复核，不提取业务输入。 */
    List<BusinessScope> scopes(@Param("reader") Reader reader, @Param("q") Query query);

    /** 与分页共享可见记录和筛选条件。 */
    Counts counts(@Param("access") Access access, @Param("q") Query query);

    /** 按提交时间、来源、原编号稳定排序，不从各业务入口先取一页再合并。 */
    List<Row> rows(@Param("access") Access access, @Param("q") Query query, @Param("offset") long offset);
}
