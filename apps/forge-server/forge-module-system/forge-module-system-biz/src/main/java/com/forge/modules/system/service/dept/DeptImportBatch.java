package com.forge.modules.system.service.dept;

import com.forge.modules.system.dto.dept.DeptImportResult.RowError;
import com.forge.modules.system.dto.dept.DeptRequest;

import java.util.List;

/**
 * 已解析的工作簿，保留无效数据行以定位错误和失效的上级引用。
 *
 * @param rows 工作簿内的非空数据行
 * @param errors 单元格解析错误
 */
public record DeptImportBatch(List<Row> rows, List<RowError> errors) {

    /**
     * Excel 非空数据行。
     *
     * @param rowNumber Excel 原行号
     * @param parentPath 从顶级到直接上级的名称列表，顶级部门为空，路径解析失败为 null
     * @param request 已转换的部门字段，单元格错误随批次返回
     */
    public record Row(int rowNumber, List<String> parentPath, DeptRequest request) {
    }
}
