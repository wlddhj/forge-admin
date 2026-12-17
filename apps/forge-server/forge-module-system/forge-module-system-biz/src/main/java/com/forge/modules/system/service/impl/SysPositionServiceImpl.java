package com.forge.modules.system.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.modules.system.dto.position.PositionQueryRequest;
import com.forge.modules.system.dto.position.PositionRequest;
import com.forge.modules.system.dto.position.PositionResponse;
import com.forge.modules.system.entity.SysPosition;
import com.forge.modules.system.mapper.SysPositionMapper;
import com.forge.modules.system.service.AdminAccess;
import com.forge.modules.system.service.SysPositionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 岗位服务实现
 */
@Service
@RequiredArgsConstructor
public class SysPositionServiceImpl extends ServiceImpl<SysPositionMapper, SysPosition> implements SysPositionService {

    private final SysPositionMapper sysPositionMapper;
    private final AdminAccess adminAccess;

    @Override
    public Page<PositionResponse> pagePositions(PositionQueryRequest request) {
        Page<SysPosition> page = new Page<>(request.getPageNum(), request.getPageSize());

        // 使用带数据权限过滤的查询方法
        Page<SysPosition> positionPage = (Page<SysPosition>) sysPositionMapper.selectPositionPageWithPermission(
                page,
                request.getPositionName(),
                request.getPositionCode(),
                request.getStatus(),
                request.getDeptId()
        );

        Page<PositionResponse> responsePage = new Page<>();
        responsePage.setCurrent(positionPage.getCurrent());
        responsePage.setSize(positionPage.getSize());
        responsePage.setTotal(positionPage.getTotal());
        responsePage.setRecords(positionPage.getRecords().stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList()));

        return responsePage;
    }

    @Override
    public List<PositionResponse> getAllPositions() {
        // 使用带数据权限过滤的查询方法
        return sysPositionMapper.selectPositionListWithPermission(
                        null,
                        null,
                        1,
                        null
                )
                .stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    @Override
    public PositionResponse getPositionDetail(Long id) {
        SysPosition position = managedPositions(List.of(id), false).getFirst();
        return convertToResponse(position);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addPosition(PositionRequest request) {
        adminAccess.tenant();
        // 检查岗位编码是否存在
        if (lambdaQuery().eq(SysPosition::getPositionCode, request.getPositionCode()).exists()) {
            throw new BusinessException(ResultCode.DATA_EXISTS.getCode(), "岗位编码已存在");
        }
        if (request.getDeptId() != null) adminAccess.checkDepartments(List.of(request.getDeptId()));

        SysPosition position = new SysPosition();
        BeanUtil.copyProperties(request, position);
        save(position);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updatePosition(PositionRequest request) {
        if (request.getId() == null) throw new BusinessException(404, "岗位不存在");
        SysPosition position = managedPositions(List.of(request.getId()), true).getFirst();

        // 检查岗位编码是否重复
        if (!position.getPositionCode().equals(request.getPositionCode())) {
            if (lambdaQuery().eq(SysPosition::getPositionCode, request.getPositionCode()).exists()) {
                throw new BusinessException(ResultCode.DATA_EXISTS.getCode(), "岗位编码已存在");
            }
        }
        if (request.getDeptId() != null && !request.getDeptId().equals(position.getDeptId())) {
            adminAccess.checkDepartments(List.of(request.getDeptId()));
        }

        BeanUtil.copyProperties(request, position);
        updateById(position);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deletePositions(List<Long> ids) {
        managedPositions(ids, true);
        removeByIds(ids);
    }

    /** 非空批次必须全部可见。写入时加锁，防止校验后被移动至其他部门。 */
    private List<SysPosition> managedPositions(List<Long> ids, boolean lockRows) {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(404, "岗位不存在");
        }
        var targets = ids.stream().distinct().toList();
        var result = sysPositionMapper.selectManagedPositions(targets, lockRows);
        if (result.size() != targets.size()) throw new BusinessException(404, "岗位不存在");
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        SysPosition position = managedPositions(List.of(id), true).getFirst();
        position.setStatus(status);
        updateById(position);
    }

    private PositionResponse convertToResponse(SysPosition position) {
        PositionResponse response = new PositionResponse();
        BeanUtil.copyProperties(position, response);
        return response;
    }
}
