package com.forge.modules.contract.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.contract.entity.CtTemplateDraftTask;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/** 合同模板分章起草任务持久化。 */
@Mapper
public interface CtTemplateDraftTaskMapper extends BaseMapper<CtTemplateDraftTask> {
    /** 全局扫描仅返回任务 ID 和租户。其余读取和更新恢复租户后执行。 */
    @InterceptorIgnore(tenantLine = "true")
    List<CtTemplateDraftTask> findRunnable();
}
