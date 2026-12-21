package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiBotTemplateDraft;
import org.apache.ibatis.annotations.Mapper;

/** 租户草稿专用表。模板目录、岗位调度及任务中心不读取本表。 */
@Mapper
public interface AiBotTemplateDraftMapper extends BaseMapper<AiBotTemplateDraft> {}
