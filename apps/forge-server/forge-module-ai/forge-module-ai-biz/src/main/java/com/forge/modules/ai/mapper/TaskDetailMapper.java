package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.JobExecution.Reader;
import com.forge.modules.ai.dto.agent.TaskCenter.Row;
import com.forge.modules.ai.dto.agent.TaskDetail.Anchor;
import com.forge.modules.ai.dto.agent.TaskDetail.Attempt;
import com.forge.modules.ai.dto.agent.TaskDetail.Event;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 只接受任务中心已授权的行和服务端身份，不直接使用请求中的关联编号。 */
@Mapper
public interface TaskDetailMapper {
    /** 从原记录校验关联运行和执行身份，独立提取执行器心跳。 */
    Anchor anchor(@Param("reader") Reader reader, @Param("row") Row row);

    /** 在原窗口内读取所有尝试，禁止跨租户、岗位或负责人拼接。 */
    List<Attempt> attempts(@Param("reader") Reader reader, @Param("row") Row row);

    /** 返回本人长任务的子运行，兼容只有失败运行编号的历史记录。 */
    List<Long> children(@Param("reader") Reader reader, @Param("row") Row row);

    /** 按事件序号倒序读取有权限的窗口，多取一条用于识别截断。 */
    List<Event> events(@Param("reader") Reader reader, @Param("row") Row row,
                       @Param("anchor") Anchor anchor, @Param("limit") int limit);
}
