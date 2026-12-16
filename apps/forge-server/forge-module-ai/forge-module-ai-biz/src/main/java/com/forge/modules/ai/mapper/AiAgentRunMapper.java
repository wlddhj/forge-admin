package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.response.AgentConversationResponse;
import com.forge.modules.ai.entity.AiAgentRun;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** Agent 运行和会话历史持久层。 */
@Mapper
public interface AiAgentRunMapper extends BaseMapper<AiAgentRun> {

    /**
     * 当前用户的 Agent 对话列表：按会话聚合运行次数，取最近 100 个会话
     */
    List<AgentConversationResponse> selectAgentConversations(Long userId);

    /** 平台版跨租户定位，私有版必须传所属租户和带范围的引用。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentRun> findSkillRuns(@Param("ref") String ref, @Param("scoped") String scoped,
                                   @Param("tenantId") Long tenantId);

    /** 跨租户只扫描长期无心跳、且没有队列接管的运行定位符。offsetSeconds 相对于数据库时间，必须为负数。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentRun> findAbandoned(@Param("offsetSeconds") int offsetSeconds);

    /** 按租户、旧状态、心跳时间及队列归属重新校验后结束已中断的运行。 */
    @InterceptorIgnore(tenantLine = "true")
    int failAbandoned(@Param("id") Long id, @Param("tenantId") Long tenantId,
                      @Param("offsetSeconds") int offsetSeconds, @Param("message") String message);
}
