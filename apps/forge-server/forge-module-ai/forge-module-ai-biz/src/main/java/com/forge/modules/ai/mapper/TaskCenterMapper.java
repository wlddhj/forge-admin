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
    List<BusinessScope> scopes(@Param("reader") Reader reader, @Param("q") Query query, @Param("focus") Long id);

    /** 详情只允许在指定来源中定位一条可见记录。 */
    Row locate(@Param("access") Access access, @Param("q") Query query, @Param("focus") long id);

    /** 返回当前本人有权办理的待办，不包含审批内容和候选人名单。 */
    Long pendingTodo(@Param("access") Access access, @Param("run") long runId);

    /** 与分页共享可见记录和筛选条件。 */
    Counts counts(@Param("access") Access access, @Param("q") Query query);

    /** 按提交时间、来源、原编号稳定排序，不从各业务入口先取一页再合并。 */
    List<Row> rows(@Param("access") Access access, @Param("q") Query query, @Param("offset") long offset);
}
