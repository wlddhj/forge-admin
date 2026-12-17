package com.forge.modules.system.service.impl;

import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import com.forge.common.cache.DictTransCacheRefresher;
import com.forge.common.exception.BusinessException;
import com.forge.modules.system.dto.dict.DictTypeRequest;
import com.forge.modules.system.entity.SysDictType;
import com.forge.modules.system.mapper.SysDictDataMapper;
import com.forge.modules.system.mapper.SysDictTypeMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 验证系统内置字典的删除保护及字典类型写操作对翻译缓存的影响。
 */
class SysDictTypeServiceImplTest {

    private SysDictTypeMapper typeMapper;
    private SysDictDataMapper dataMapper;
    private DictTransCacheRefresher refresher;
    private SysDictTypeServiceImpl service;

    @BeforeEach
    void setUp() {
        typeMapper = mock(SysDictTypeMapper.class);
        dataMapper = mock(SysDictDataMapper.class);
        refresher = mock(DictTransCacheRefresher.class);
        service = spy(new SysDictTypeServiceImpl(typeMapper, dataMapper, refresher));
    }

    private SysDictType entity(Long id, String dictType) {
        SysDictType t = new SysDictType();
        t.setId(id);
        t.setDictType(dictType);
        t.setIsSystem(0);
        return t;
    }

    private DictTypeRequest request(Long id, String dictType) {
        DictTypeRequest r = new DictTypeRequest();
        r.setId(id);
        r.setDictType(dictType);
        return r;
    }

    @Test
    void deleteDictTypes_rejectsDisabledSystemType() {
        SysDictType builtIn = entity(1L, "sys_user_sex");
        builtIn.setIsSystem(1);
        builtIn.setStatus(0);
        doReturn(List.of(builtIn)).when(typeMapper).selectList(any());

        BusinessException error = assertThrows(BusinessException.class,
                () -> service.deleteDictTypes(List.of(1L)));

        assertEquals(400, error.getCode());
        assertEquals("系统内置字典不能删除", error.getMessage());
        verify(service, never()).removeByIds(anyList());
        verifyNoInteractions(refresher);
    }

    @Test
    void deleteDictTypes_rejectsEntireMixedBatch() {
        SysDictType builtIn = entity(2L, "sys_normal_disable");
        builtIn.setIsSystem(1);
        doReturn(List.of(entity(1L, "custom"), builtIn)).when(typeMapper).selectList(any());

        assertThrows(BusinessException.class, () -> service.deleteDictTypes(List.of(1L, 2L)));

        verify(service, never()).removeByIds(anyList());
        verifyNoInteractions(refresher);
    }

    @Test
    void deleteDictTypes_removesOnlyCheckedTypesAndEvictsDistinctGroups() {
        doReturn(List.of(entity(1L, "a"), entity(2L, "b"), entity(3L, "a")))
                .when(typeMapper).selectList(any());
        doReturn(true).when(service).removeByIds(anyList());

        service.deleteDictTypes(List.of(1L, 2L, 3L, 4L));

        verify(service).removeByIds(List.of(1L, 2L, 3L));
        // 同类型去重：a、b 各移除一次
        verify(refresher).removeTypeAfterCommit("a");
        verify(refresher).removeTypeAfterCommit("b");
    }

    @Test
    void updateDictType_renamed_removesOldAndRefreshesNew() {
        doReturn(entity(10L, "old")).when(service).getById(10L);
        @SuppressWarnings("unchecked")
        LambdaQueryChainWrapper<SysDictType> chain = mock(LambdaQueryChainWrapper.class);
        doReturn(chain).when(service).lambdaQuery();
        doReturn(chain).when(chain).eq(any(SFunction.class), any());
        doReturn(false).when(chain).exists();
        doReturn(true).when(service).updateById(any(SysDictType.class));

        service.updateDictType(request(10L, "new"));

        verify(refresher).removeTypeAfterCommit("old");
        verify(refresher).refreshTypesAfterCommit("new");
    }

    @Test
    void updateDictType_notRenamed_neverTouchesRefresher() {
        doReturn(entity(10L, "same")).when(service).getById(10L);
        doReturn(true).when(service).updateById(any(SysDictType.class));

        service.updateDictType(request(10L, "same"));

        verifyNoInteractions(refresher);
    }

    @Test
    void addDictType_neverTouchesRefresher() {
        @SuppressWarnings("unchecked")
        LambdaQueryChainWrapper<SysDictType> chain = mock(LambdaQueryChainWrapper.class);
        doReturn(chain).when(service).lambdaQuery();
        doReturn(chain).when(chain).eq(any(SFunction.class), any());
        doReturn(false).when(chain).exists();
        doReturn(true).when(service).save(any(SysDictType.class));

        service.addDictType(request(null, "fresh"));

        // 新类型尚无数据：首个数据写入口再触发刷新
        verifyNoInteractions(refresher);
    }
}
