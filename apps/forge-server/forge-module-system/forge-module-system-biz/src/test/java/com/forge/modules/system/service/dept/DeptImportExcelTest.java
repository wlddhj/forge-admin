package com.forge.modules.system.service.dept;

import com.forge.common.exception.BusinessException;
import com.forge.modules.system.dto.dept.DeptImportResult.RowError;
import com.forge.modules.system.util.DictLabelUtils;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

/** 覆盖模板、Excel 原行号和不能经普通字符串转换的单元格。 */
class DeptImportExcelTest {

    private static final List<String> HEADERS = List.of("部门名称", "上级部门路径", "负责人账号", "联系电话", "邮箱", "排序", "状态");
    private final DeptImportExcel excel = new DeptImportExcel();

    @Test
    void separatesExamplesFromTheImportSheetAndKeepsPhoneText() throws IOException {
        MockHttpServletResponse response = new MockHttpServletResponse();
        excel.downloadTemplate(response);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            Sheet sheet = workbook.getSheetAt(0);
            Sheet examples = workbook.getSheetAt(1);
            assertEquals(2, workbook.getNumberOfSheets());
            assertEquals("部门列表", sheet.getSheetName());
            assertEquals("填写示例", examples.getSheetName());
            for (int column = 0; column < HEADERS.size(); column++) {
                assertEquals(HEADERS.get(column), sheet.getRow(0).getCell(column).getStringCellValue());
                assertEquals(HEADERS.get(column), examples.getRow(0).getCell(column).getStringCellValue());
            }
            assertEquals("@", sheet.getColumnStyle(3).getDataFormatString());
            assertEquals("@", sheet.getColumnStyle(2).getDataFormatString());
            assertEquals(1, sheet.getPhysicalNumberOfRows());
            assertEquals(6, examples.getPhysicalNumberOfRows());
            assertEquals("010-00000001", examples.getRow(1).getCell(3).getStringCellValue());
            assertEquals("chenning", examples.getRow(1).getCell(2).getStringCellValue());
            assertEquals("总部/华东区", examples.getRow(3).getCell(1).getStringCellValue());
            assertEquals("总部/华南区", examples.getRow(5).getCell(1).getStringCellValue());
        }

        MockMultipartFile file = new MockMultipartFile("file", "部门导入模板.xlsx", null, response.getContentAsByteArray());
        assertEquals("Excel 中没有部门数据", assertThrows(BusinessException.class, () -> excel.read(file)).getMessage());
    }

    @Test
    void acceptsLegacyLeaderHeaderForAccountValues() throws IOException {
        DeptImportBatch batch = excel.read(workbook(sheet -> {
            sheet.getRow(0).getCell(2).setCellValue("负责人");
            Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("客服组");
            row.createCell(2).setCellValue("member01");
        }));

        assertTrue(batch.errors().isEmpty());
        assertEquals("member01", batch.rows().getFirst().request().getLeader());
    }

    @Test
    void preservesPhoneTextDefaultsAndEscapedParentPath() throws IOException {
        try (MockedStatic<DictLabelUtils> dict = mockStatic(DictLabelUtils.class)) {
            dict.when(() -> DictLabelUtils.resolveMap("sys_normal_disable")).thenReturn(Map.of("0", "禁用", "1", "启用"));
            DeptImportBatch batch = excel.read(workbook(sheet -> {
                Row row = sheet.createRow(4);
                row.createCell(0).setCellValue(" 客服组 ");
                row.createCell(1).setCellValue(" 总部 / 华东\\/直营网点 ");
                row.createCell(3).setCellValue("010-00000001");
                row.createCell(6).setCellValue("禁用");
            }));

            assertTrue(batch.errors().isEmpty());
            DeptImportBatch.Row row = batch.rows().getFirst();
            assertEquals(5, row.rowNumber());
            assertEquals(List.of("总部", "华东/直营网点"), row.parentPath());
            assertEquals("客服组", row.request().getDeptName());
            assertEquals("010-00000001", row.request().getPhone());
            assertEquals(0, row.request().getSortOrder());
            assertEquals(0, row.request().getStatus());
        }
    }

    @Test
    void reportsWrongCellTypesAndActualRowNumberAfterBlankRows() throws IOException {
        DeptImportBatch batch = excel.read(workbook(sheet -> {
            sheet.createRow(1);
            Row row = sheet.createRow(6);
            row.createCell(0).setCellFormula("\"客服组\"");
            row.createCell(3).setCellValue(1000000001);
            row.createCell(4).setCellValue("invalid-email");
            row.createCell(5).setCellValue(1.5);
            row.createCell(6).setCellValue(2);
        }));

        assertEquals(List.of("部门名称", "联系电话", "邮箱", "排序", "状态"), batch.errors().stream().map(RowError::field).toList());
        assertTrue(batch.errors().stream().allMatch(error -> error.rowNumber() == 7));
    }

    @Test
    void rejectsInvalidHeaderAndRowsOverLimit() throws IOException {
        MockMultipartFile invalidHeader = workbook(sheet -> sheet.getRow(0).getCell(0).setCellValue("错误列名"));
        MockMultipartFile tooManyRows = workbook(sheet -> {
            for (int row = 1; row <= 1_001; row++) {
                sheet.createRow(row).createCell(0).setCellValue("部门 " + row);
            }
        });
        assertTrue(assertThrows(BusinessException.class, () -> excel.read(invalidHeader)).getMessage().contains("表头"));
        assertTrue(assertThrows(BusinessException.class, () -> excel.read(tooManyRows)).getMessage().contains("1,000"));
    }

    private MockMultipartFile workbook(Consumer<Sheet> populate) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("部门列表");
            Row header = sheet.createRow(0);
            for (int column = 0; column < HEADERS.size(); column++) {
                header.createCell(column).setCellValue(HEADERS.get(column));
            }
            populate.accept(sheet);
            workbook.createSheet("说明").createRow(1).createCell(0).setCellValue("忽略第二张工作表");
            workbook.write(output);
            return new MockMultipartFile("file", "部门导入.xlsx", null, output.toByteArray());
        }
    }
}
