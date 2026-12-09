package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiAgentTask;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/** 通用 Agent 后台任务持久层。 */
@Mapper
public interface AiAgentTaskMapper extends BaseMapper<AiAgentTask> {
    /** 仅扫描待领取任务的 ID 和租户。领取与执行都回到记录自身租户。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentTask> findRunnable();
}
