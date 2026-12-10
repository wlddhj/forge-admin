package com.forge.modules.system.service.dept;

import com.forge.modules.system.dto.dept.DeptImportResult.RowError;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.service.dept.DeptImportBatch.Row;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 覆盖导入路径与原 Excel 行号的对应关系。 */
class DeptImportPlanTest {

    @Test
    void sortsBatchParentsBeforeChildrenAndKeepsNamesInDifferentBranches() {
        DeptImportBatch batch = new DeptImportBatch(List.of(
                row(2, "客服组", "总部", "华东区"),
                row(3, "客服组", "总部", "华南区"),
                row(4, "华东区", "总部"),
                row(5, "总部")), List.of());
        DeptImportPlan plan = DeptImportPlan.resolve(batch, List.of(), Map.of());

        assertEquals(List.of(5, 4, 2), plan.orderedRows().stream().map(item -> item.row().rowNumber()).toList());
        assertEquals(List.of(3), plan.result(1L, 0).errors().stream().map(RowError::rowNumber).toList());
        assertEquals(3, plan.result(1L, 0).validRows());
    }

    @Test
    void identifiesBothDuplicateRowsAndRejectsTheirDependentChild() {
        DeptImportBatch batch = new DeptImportBatch(List.of(
                row(2, "总部"), row(4, "总部"), row(6, "客服组", "总部")), List.of());
        DeptImportPlan plan = DeptImportPlan.resolve(batch, List.of(), Map.of());

        assertEquals(List.of(2, 4, 6), plan.result(1L, 0).errors().stream().map(RowError::rowNumber).toList());
        assertEquals(0, plan.result(1L, 0).validRows());
    }

    @Test
    void rejectsAmbiguousPathAndStaleAncestors() {
        DeptImportBatch batch = new DeptImportBatch(List.of(
                row(2, "客服组", "总部"),
                row(4, "南区", "分部"),
                row(6, "北区", "外地"),
                row(7, "外地")), List.of(new RowError(7, "状态", "无效")));
        DeptImportPlan plan = DeptImportPlan.resolve(batch, List.of(
                dept(1L, "总部", 0L, "0"), dept(2L, "总部", 0L, "0"), dept(3L, "分部", 0L, "0,99")), Map.of());

        List<RowError> errors = plan.result(1L, 0).errors();
        assertEquals(List.of(2, 4, 6, 7), errors.stream().map(RowError::rowNumber).toList());
        assertTrue(errors.get(0).message().contains("匹配多个部门"));
        assertTrue(errors.get(1).message().contains("祖级数据"));
        assertTrue(errors.get(2).message().contains("修正文件"));
    }

    private static Row row(int number, String name, String... parent) {
        DeptRequest request = new DeptRequest();
        request.setDeptName(name);
        return new Row(number, List.of(parent), request);
    }

    private static SysDept dept(Long id, String name, Long parentId, String ancestors) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setDeptName(name);
        dept.setParentId(parentId);
        dept.setAncestors(ancestors);
        return dept;
    }
}
