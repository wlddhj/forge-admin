package com.forge.modules.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.forge.framework.mybatis.annotation.DataPermission;
import com.forge.modules.system.entity.SysUserPosition;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 用户岗位关联 Mapper
 *
 * @author standadmin
 */
@Mapper
public interface SysUserPositionMapper extends BaseMapper<SysUserPosition> {

    /**
     * 删除用户岗位关联
     */
    int deleteByUserId(@Param("userId") Long userId);

    /**
     * 批量插入用户岗位
     */
    int batchInsert(@Param("list") List<SysUserPosition> list);

    /**
     * 用户管理回显，只返回当前操作者可见的岗位 ID。
     */
    @DataPermission
    List<Long> selectPositionIdsByUserId(@Param("userId") Long userId);

    /**
     * 用户列表与详情的岗位名使用岗位列表数据范围。
     */
    @DataPermission
    List<String> selectPositionNamesByUserId(@Param("userId") Long userId);
}
