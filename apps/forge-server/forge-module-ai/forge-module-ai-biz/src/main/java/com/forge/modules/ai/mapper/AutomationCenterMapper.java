package com.forge.modules.ai.mapper;

import com.forge.modules.ai.dto.agent.AutomationCenter.Access;
import com.forge.modules.ai.dto.agent.AutomationCenter.Count;
import com.forge.modules.ai.dto.agent.AutomationCenter.Key;
import com.forge.modules.ai.dto.agent.AutomationCenter.Query;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 仅查询自动化计划索引，禁止关联执行流水导致同一任务被重复计数。 */
@Mapper
public interface AutomationCenterMapper {
    /** 按实际授权、关键词和状态分别计数。 */
    List<Count> counts(@Param("scope") Access scope, @Param("q") Query query);

    /** 先合并所有可见计划再分页，offset 为从零开始的记录偏移量。 */
    List<Key> keys(@Param("scope") Access scope, @Param("q") Query query, @Param("offset") long offset);
}
