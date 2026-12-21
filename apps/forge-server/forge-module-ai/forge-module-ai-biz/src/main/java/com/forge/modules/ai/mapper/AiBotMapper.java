package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiBot;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/** 租户岗位持久层。 */
@Mapper
public interface AiBotMapper extends BaseMapper<AiBot> {
    /** 仅对负责人查询原巡检尝试，验证当前服务身份与历史授权快照是否一致。 */
    int matchingAttempt(@Param("bot") AiBot bot, @Param("execution") long execution);

    /** 调度器跨租户只取到期岗位编号和租户，回到租户并锁定岗位后再核对窗口。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiBot> due(@Param("now") LocalDateTime now);
}
