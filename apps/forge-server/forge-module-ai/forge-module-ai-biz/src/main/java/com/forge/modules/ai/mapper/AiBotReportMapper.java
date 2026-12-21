package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.ai.dto.agent.BotReportDtos.Summary;
import com.forge.modules.ai.entity.AiBotReport;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 汇报事件和收发箱查询，跨租户只能扫描待提审的定位符。 */
@Mapper
public interface AiBotReportMapper extends BaseMapper<AiBotReport> {
    /** 只取尚未产生待办且未被阻止的事件，分发器按租户重新进入。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiBotReport> pending();

    /** 根据请求身份投影本人发起或已向本人投递的记录，状态沿用原审批命令。 */
    Page<Summary> page(Page<Summary> page, @Param("tenant") long tenant, @Param("actor") long actor,
                       @Param("inbox") boolean inbox, @Param("codes") List<String> codes);
}
