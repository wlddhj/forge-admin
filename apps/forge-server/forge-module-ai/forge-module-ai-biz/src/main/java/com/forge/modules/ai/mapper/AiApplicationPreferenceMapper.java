package com.forge.modules.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.modules.ai.entity.AiApplicationPreference;
import org.apache.ibatis.annotations.Mapper;

/** 收藏和访问时间共用一行，所有读写由应用中心限定操作租户和本人。 */
@Mapper
public interface AiApplicationPreferenceMapper extends BaseMapper<AiApplicationPreference> {
}
