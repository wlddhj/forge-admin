package com.forge.modules.system.service.impl;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.forge.common.exception.BusinessException;
import com.forge.modules.system.dto.position.PositionRequest;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.entity.SysPosition;
import com.forge.modules.system.mapper.SysDeptMapper;
import com.forge.modules.system.mapper.SysPositionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * SysPositionServiceImpl 所属部门：保存前校验部门存在、清空部门可写入 NULL、状态切换不触碰部门
 */
class SysPositionServiceImplTest {

    private SysPositionMapper positionMapper;
    private SysDeptMapper deptMapper;
    private SysPositionServiceImpl service;

    @BeforeEach
    void setUp() {
        positionMapper = mock(SysPositionMapper.class);
        deptMapper = mock(SysDeptMapper.class);
        service = spy(new SysPositionServiceImpl(positionMapper, deptMapper));
    }

    private PositionRequest request(Long id, Long deptId) {
        PositionRequest r = new PositionRequest();
        r.setId(id);
        r.setPositionName("开发工程师");
        r.setPositionCode("DEV");
        r.setDeptId(deptId);
        return r;
    }

    private SysPosition existing(Long id, Long deptId) {
        SysPosition p = new SysPosition();
        p.setId(id);
        p.setPositionName("开发工程师");
        p.setPositionCode("DEV");
        p.setDeptId(deptId);
        return p;
    }

    /** 岗位编码查重链路 lambdaQuery().eq(...).exists() 放行（编码可用） */
    private void stubCodeAvailable() {
        @SuppressWarnings("unchecked")
        LambdaQueryChainWrapper<SysPosition> chain = mock(LambdaQueryChainWrapper.class);
        doReturn(chain).when(service).lambdaQuery();
        doReturn(chain).when(chain).eq(any(SFunction.class), any());
        doReturn(false).when(chain).exists();
    }

    @Test
    void addPosition_withDept_savesDeptId() {
        stubCodeAvailable();
        doReturn(new SysDept()).when(deptMapper).selectById(2L);
        doReturn(true).when(service).save(any(SysPosition.class));

        service.addPosition(request(null, 2L));

        ArgumentCaptor<SysPosition> captor = ArgumentCaptor.forClass(SysPosition.class);
        verify(service).save(captor.capture());
        assertEquals(2L, captor.getValue().getDeptId());
    }

    @Test
    void addPosition_withoutDept_skipsDeptLookup() {
        stubCodeAvailable();
        doReturn(true).when(service).save(any(SysPosition.class));

        service.addPosition(request(null, null));

        verifyNoInteractions(deptMapper);
    }

    @Test
    void addPosition_unknownDept_throwsAndNeverSaves() {
        stubCodeAvailable();
        // mock 默认返回 null：部门不存在（或已被租户拦截器滤掉）

        assertThrows(BusinessException.class, () -> service.addPosition(request(null, 99L)));

        verify(service, never()).save(any(SysPosition.class));
    }

    @Test
    void updatePosition_unknownDept_throwsAndNeverUpdates() {
        doReturn(existing(1L, 2L)).when(service).getById(1L);

        assertThrows(BusinessException.class, () -> service.updatePosition(request(1L, 99L)));

        verify(service, never()).updateById(any(SysPosition.class));
    }

    @Test
    void updatePosition_clearDept_passesNullDeptIdToUpdate() throws NoSuchFieldException {
        doReturn(existing(1L, 2L)).when(service).getById(1L);
        doReturn(true).when(service).updateById(any(SysPosition.class));

        service.updatePosition(request(1L, null));

        ArgumentCaptor<SysPosition> captor = ArgumentCaptor.forClass(SysPosition.class);
        verify(service).updateById(captor.capture());
        assertNull(captor.getValue().getDeptId());
        // updateById 默认跳过 null 字段：清空能落库依赖实体上的 ALWAYS 更新策略
        TableField deptIdField = SysPosition.class.getDeclaredField("deptId").getAnnotation(TableField.class);
        assertEquals(FieldStrategy.ALWAYS, deptIdField.updateStrategy());
    }

    @Test
    void updateStatus_keepsDeptId() {
        doReturn(existing(1L, 2L)).when(service).getById(1L);
        doReturn(true).when(service).updateById(any(SysPosition.class));

        service.updateStatus(1L, 0);

        ArgumentCaptor<SysPosition> captor = ArgumentCaptor.forClass(SysPosition.class);
        verify(service).updateById(captor.capture());
        assertEquals(2L, captor.getValue().getDeptId());
        assertEquals(0, captor.getValue().getStatus());
        // 状态切换不涉及部门：既不校验部门，也不会把 dept_id 清空
        verifyNoInteractions(deptMapper);
    }
}
