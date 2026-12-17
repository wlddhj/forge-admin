package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.system.dto.position.PositionQueryRequest;
import com.forge.modules.system.dto.position.PositionRequest;
import com.forge.modules.system.dto.position.PositionResponse;

import java.util.List;

/**
 * 岗位服务接口
 */
public interface SysPositionService {

    /**
     * 分页查询岗位
     */
    Page<PositionResponse> pagePositions(PositionQueryRequest request);

    /**
     * 获取数据范围内的启用岗位
     */
    List<PositionResponse> getAllPositions();

    /**
     * 获取可见岗位详情，越界和不存在均返回 404
     */
    PositionResponse getPositionDetail(Long id);

    /**
     * 新增岗位
     */
    void addPosition(PositionRequest request);

    /**
     * 更新岗位
     */
    void updatePosition(PositionRequest request);

    /**
     * 删除可见岗位，批次包含不可见记录时整体拒绝
     */
    void deletePositions(List<Long> ids);

    /**
     * 更新状态
     */
    void updateStatus(Long id, Integer status);
}
