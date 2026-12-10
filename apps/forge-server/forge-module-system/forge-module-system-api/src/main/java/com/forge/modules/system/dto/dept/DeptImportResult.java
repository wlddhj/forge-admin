package com.forge.modules.system.dto.dept;

import java.util.List;

/**
 * 部门导入的批次结果。
 *
 * @param tenantId 校验或写入所使用的租户
 * @param totalRows Excel 中的非空数据行数
 * @param validRows 通过校验的数据行数
 * @param createdCount 已提交的新增数，预校验或批次失败时为 0
 * @param errors 行级错误，按原 Excel 行号排列
 */
public record DeptImportResult(Long tenantId, int totalRows, int validRows, int createdCount, List<RowError> errors) {

    /**
     * 可由用户定位和修正的导入错误。
     *
     * @param rowNumber Excel 行号，从 1 开始
     * @param field 模板列名
     * @param message 修正原因
     */
    public record RowError(int rowNumber, String field, String message) {
    }
}
