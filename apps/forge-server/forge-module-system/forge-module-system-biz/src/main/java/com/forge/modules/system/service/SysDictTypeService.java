package com.forge.modules.system.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.forge.modules.system.dto.dict.DictTypeQueryRequest;
import com.forge.modules.system.dto.dict.DictTypeRequest;
import com.forge.modules.system.dto.dict.DictTypeResponse;

import java.util.List;

/**
 * 字典类型服务接口
 */
public interface SysDictTypeService {

    Page<DictTypeResponse> pageDictTypes(DictTypeQueryRequest request);

    List<DictTypeResponse> getAllDictTypes();

    DictTypeResponse getDictTypeDetail(Long id);

    void addDictType(DictTypeRequest request);

    void updateDictType(DictTypeRequest request);

    /** 按 ID 批量逻辑删除字典类型。只要包含系统内置字典，整批拒绝，停用后也不能删除。 */
    void deleteDictTypes(List<Long> ids);

    void updateStatus(Long id, Integer status);
}
