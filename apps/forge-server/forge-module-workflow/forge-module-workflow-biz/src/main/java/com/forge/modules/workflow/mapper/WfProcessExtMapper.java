package com.forge.modules.workflow.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.workflow.entity.WfProcessExt;
import com.forge.modules.workflow.framework.WorkflowProcessFinderRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 流程定义扩展 Mapper - FlowLong 版本
 *
 * @author forge-admin
 */
@Mapper
public interface WfProcessExtMapper extends BaseMapper<WfProcessExt> {

    /**
     * 只读当前租户的生效部署，不受管理列表分页、分类和搜索条件影响。
     * 引擎的租户列为字符串，扩展和表单为数字。按发起弹窗的加载条件排除无权读取或已停用的关联表单。
     * 同一部署须仍有关联扩展，历史部署不得沿用重新部署后的名单。业务表单不从 wf_form 加载。
     * 首次加载传 null，复核只查指定编号。描述可能是长文本，列表只取开头供区分用途。
     */
    List<WorkflowProcessFinderRow> selectForFinder(@Param("tenant") long tenant,
                                                   @Param("engineTenant") String engineTenant,
                                                   @Param("active") int active, @Param("readForm") boolean readForm,
                                                   @Param("ids") List<String> ids);
}
