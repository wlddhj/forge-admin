package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.agent.BotDtos.Execution;
import com.forge.modules.ai.dto.agent.BotDtos.Usage;
import com.forge.modules.ai.entity.AiBotExecution;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 触发、尝试与额度共用一行，跨租户扫描不得读取身份、结果或业务数据。 */
@Mapper
public interface AiBotExecutionMapper extends BaseMapper<AiBotExecution> {
    /** 在数据库中汇总当页岗位的当日占用，避免随执行次数增加而加载所有流水。 */
    List<Usage> usage(@Param("tenant") long tenant, @Param("owner") long owner,
                      @Param("ids") List<Long> ids, @Param("day") LocalDate day);

    /** 返回不含草稿的尝试，按原窗口核对是否已有后继，兼容两次尝试分属不同分页。 */
    Page<Execution> history(Page<Execution> page, @Param("tenant") long tenant,
                            @Param("owner") long owner, @Param("bot") long bot);

    /** 用于后台领取和超时收尾，只投影路由编号和截止时间。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiBotExecution> pending(@Param("now") LocalDateTime now);
}
