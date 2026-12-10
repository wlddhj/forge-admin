package com.forge.modules.system.service.impl;

import com.forge.common.exception.BusinessException;
import com.forge.common.response.ResultCode;
import com.forge.framework.tenant.config.TenantProperties;
import com.forge.framework.tenant.core.context.TenantContextHolder;
import com.forge.modules.system.mapper.SysDeptMapper;
import com.forge.modules.system.mapper.SysTenantMapper;
import com.forge.modules.system.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SysDeptServiceImpl.deleteDept 引用完整性：子部门 → 用户 → 岗位 三道检查，任一命中即拒绝删除
 */
class SysDeptServiceImplTest {

    private SysDeptMapper deptMapper;
    private SysDeptServiceImpl service;

    @BeforeEach
    void setUp() {
        deptMapper = mock(SysDeptMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        when(tenantMapper.lockForDepartmentWrite(1L)).thenReturn(1L);
        TenantContextHolder.setTenantId(1L);
        service = spy(new SysDeptServiceImpl(deptMapper, tenantMapper, mock(SysUserMapper.class), new TenantProperties()));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
        TenantContextHolder.clear();
    }

    @Test
    void deleteDept_hasPositions_throwsAndNeverRemoves() {
        when(deptMapper.hasPositions(1L)).thenReturn(1);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.deleteDept(1L));

        assertEquals(ResultCode.DEPT_HAS_POSITIONS.getCode(), ex.getCode());
        verify(service, never()).removeById(any(Serializable.class));
    }

    @Test
    void deleteDept_hasChildren_throwsBeforeCheckingPositions() {
        when(deptMapper.hasChildren(1L)).thenReturn(1);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.deleteDept(1L));

        assertEquals(ResultCode.DEPT_HAS_CHILDREN.getCode(), ex.getCode());
        verify(deptMapper, never()).hasPositions(any());
    }

    @Test
    void deleteDept_noPositions_removes() {
        doReturn(List.of()).when(service).list();
        doReturn(true).when(service).removeById(1L);

        service.deleteDept(1L);

        verify(deptMapper).hasPositions(1L);
        verify(service).removeById(1L);
        verify(service, never()).list();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(service).list();
    }
}
