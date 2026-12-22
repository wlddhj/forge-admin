package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.dto.cost.Cost.Filter;
import com.forge.modules.ai.dto.cost.Cost.Summary;
import com.forge.modules.ai.dto.response.AgentChatSources.MemberBill;
import com.forge.modules.ai.entity.AiCostCall;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

/** 费用明细和汇总共用筛选条件，平台只提供按月、租户聚合结果。 */
@Mapper
public interface AiCostCallMapper extends BaseMapper<AiCostCall> {
    /** 个人查询强制 owner，租户查询由有权限的入口传空。 */
    List<AiCostCall> details(@Param("tenant") long tenant, @Param("owner") Long owner,
                             @Param("f") Filter filter, @Param("offset") int offset);

    /** 统计所有匹配的调用，忽略分页。 */
    Summary summary(@Param("tenant") long tenant, @Param("owner") Long owner, @Param("f") Filter filter);

    /** 本人对话按实际调用成员分组，跨月也只合计指定团队的一次运行。主管和总结共享空成员组。 */
    List<MemberBill> teamBills(@Param("tenant") long tenant, @Param("owner") long owner,
                               @Param("team") long team, @Param("run") long run);

    /** 平台管理员跨租户按编号翻页，不返回个人、任务及技能信息。 */
    @InterceptorIgnore(tenantLine = "true")
    List<Summary> platform(@Param("month") LocalDate month, @Param("after") long after);
}
