package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiAgentOperation;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/** 业务命令的持久化队列。 */
@Mapper
public interface AiAgentOperationMapper extends BaseMapper<AiAgentOperation> {
    /** 后台扫描只返回可领取的 ID 和所属租户，读取内容、执行和更新必须切回该租户。 */
    @InterceptorIgnore(tenantLine = "true")
    List<AiAgentOperation> findReady();
}
