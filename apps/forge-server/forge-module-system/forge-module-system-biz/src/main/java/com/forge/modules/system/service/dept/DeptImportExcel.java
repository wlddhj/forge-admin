package com.forge.modules.system.service.dept;

import cn.hutool.core.lang.Validator;
import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.annotation.ExcelProperty;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.enums.CellDataTypeEnum;
import com.alibaba.excel.metadata.data.ReadCellData;
import com.alibaba.excel.read.listener.ReadListener;
import com.alibaba.excel.support.ExcelTypeEnum;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.handler.context.SheetWriteHandlerContext;
import com.alibaba.excel.write.metadata.WriteSheet;
import com.forge.common.exception.BusinessException;
import com.forge.framework.web.utils.ExcelUtils;
import com.forge.modules.system.dto.dept.DeptImportResult.RowError;
import com.forge.modules.system.dto.dept.DeptRequest;
import com.forge.modules.system.util.DictLabelUtils;
import jakarta.servlet.http.HttpServletResponse;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 生成部门导入模板，并以流式方式读取第一个工作表。 */
@Component
@Slf4j
public class DeptImportExcel {

    static final String NAME = "部门名称";
    static final String PARENT = "上级部门路径";
    static final String LEADER = "负责人账号";
    private static final String PHONE = "联系电话";
    private static final String EMAIL = "邮箱";
    private static final String SORT = "排序";
    private static final String STATUS = "状态";
    private static final List<String> HEADERS = List.of(NAME, PARENT, LEADER, PHONE, EMAIL, SORT, STATUS);
    private static final int LEADER_COLUMN = 2;
    private static final int PHONE_COLUMN = 3;
    private static final int MAX_ROWS = 1_000;
    private static final long MAX_FILE_BYTES = 5 * 1024 * 1024L;

    /** 输出带正式填写页和独立示例页的 .xlsx，负责人账号和联系电话预设文本格式。 */
    public void downloadTemplate(HttpServletResponse response) {
        List<Template> examples = List.of(
                new Template("总部", null, "chenning", "010-00000001", "office@example.com", 0, 1),
                new Template("华东区", "总部", "zhoumin", "021-00000002", "east@example.com", 10, 1),
                new Template("客服组", "总部/华东区", null, "021-00000003", null, 20, null),
                new Template("华南区", "总部", "linyue", null, "south@example.com", 20, 1),
                new Template("客服组", "总部/华南区", null, "0755-00000004", null, null, 0)
        );
        ExcelUtils.exportWorkbook(response, "部门导入模板", writer -> {
            // 导入只读第一张工作表。示例单独展示，避免直接上传模板时写入演示部门。
            writer.write(List.of(), templateSheet(0, "部门列表"));
            writer.write(examples, templateSheet(1, "填写示例"));
        });
    }

    private static WriteSheet templateSheet(int index, String name) {
        return EasyExcel.writerSheet(index, name).head(Template.class).registerWriteHandler(new SheetWriteHandler() {
            @Override
            public void afterSheetCreate(SheetWriteHandlerContext context) {
                Sheet sheet = context.getWriteSheetHolder().getSheet();
                CellStyle text = sheet.getWorkbook().createCellStyle();
                text.setDataFormat(sheet.getWorkbook().createDataFormat().getFormat("@"));
                sheet.setDefaultColumnStyle(LEADER_COLUMN, text);
                sheet.setDefaultColumnStyle(PHONE_COLUMN, text);
                sheet.setColumnWidth(PHONE_COLUMN, 20 * 256);
            }
        }).build();
    }

    /**
     * 校验工作簿格式并读取最多 1,000 条数据，保留原行号和单元格错误。
     *
     * @param file 最大 5 MiB 的 .xlsx 文件
     * @return 可供层级校验的批次
     * @throws BusinessException 文件级校验失败
     */
    public DeptImportBatch read(MultipartFile file) {
        String fileName = file.getOriginalFilename();
        if (file.isEmpty() || fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new BusinessException("请选择非空的 .xlsx 部门导入文件");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new BusinessException("文件大小不能超过 5 MiB");
        }
        // 直接接收 Excel 单元格，避免默认字符串转换丢失公式和联系电话的原始类型。
        RowReader reader = new RowReader(DictLabelUtils.resolveMap("sys_normal_disable"));
        try (InputStream input = file.getInputStream()) {
            EasyExcel.read(input).excelType(ExcelTypeEnum.XLSX).useDefaultListener(false)
                    .ignoreEmptyRow(false).headRowNumber(1).registerReadListener(reader).sheet(0).doRead();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("部门导入文件读取失败", e);
            throw new BusinessException("无法读取该 .xlsx 文件，请使用部门导入模板");
        }
        if (!reader.headerRead) {
            throw new BusinessException("第 1 行表头与部门导入模板不匹配");
        }
        if (reader.rows.isEmpty()) {
            throw new BusinessException("Excel 中没有部门数据");
        }
        return new DeptImportBatch(reader.rows, reader.errors);
    }

    /** 与导入列索引共用表头定义的模板数据。 */
    @Getter
    @AllArgsConstructor
    public static class Template {
        @ExcelProperty(value = NAME, index = 0)
        private String deptName;
        @ExcelProperty(value = PARENT, index = 1)
        private String parentPath;
        @ExcelProperty(value = LEADER, index = LEADER_COLUMN)
        private String leaderUsername;
        @ExcelProperty(value = PHONE, index = PHONE_COLUMN)
        private String phone;
        @ExcelProperty(value = EMAIL, index = 4)
        private String email;
        @ExcelProperty(value = SORT, index = 5)
        private Integer sortOrder;
        @ExcelProperty(value = STATUS, index = 6)
        private Integer status;
    }

    private static final class RowReader implements ReadListener<Map<Integer, ReadCellData<?>>> {
        private final Map<String, String> statusLabels;
        private final List<DeptImportBatch.Row> rows = new ArrayList<>();
        private final List<RowError> errors = new ArrayList<>();
        private boolean headerRead;

        private RowReader(Map<String, String> statusLabels) {
            this.statusLabels = statusLabels;
        }

        @Override
        public void invokeHead(Map<Integer, ReadCellData<?>> cells, AnalysisContext context) {
            for (int column = 0; column < HEADERS.size(); column++) {
                ReadCellData<?> cell = cells.get(column);
                // 旧模板的列名仍可解析，单元格始终按登录账号校验。
                if (cell == null || cell.getFormulaData() != null || !matchesHeader(column, cell.getStringValue())) {
                    throw new BusinessException("第 1 行表头与部门导入模板不匹配");
                }
            }
            if (hasExtraColumn(cells)) {
                throw new BusinessException("第 1 行表头与部门导入模板不匹配");
            }
            headerRead = true;
        }

        @Override
        public void invoke(Map<Integer, ReadCellData<?>> cells, AnalysisContext context) {
            if (cells.values().stream().allMatch(RowReader::isBlank)) {
                return;
            }
            if (rows.size() >= MAX_ROWS) {
                throw new BusinessException("每次最多导入 1,000 条部门数据");
            }
            int row = context.readRowHolder().getRowIndex() + 1;
            if (hasExtraColumn(cells)) {
                errors.add(new RowError(row, "表格列", "请将数据填写在模板的七列内"));
            }
            DeptRequest request = new DeptRequest();
            request.setDeptName(text(cells.get(0), row, NAME, 50, true));
            List<String> parent = parentPath(cells.get(1), row);
            request.setLeader(text(cells.get(LEADER_COLUMN), row, LEADER, 50, false));
            request.setPhone(text(cells.get(PHONE_COLUMN), row, PHONE, 20, false));
            String email = text(cells.get(4), row, EMAIL, 100, false);
            if (email != null && !Validator.isEmail(email)) {
                errors.add(new RowError(row, EMAIL, "请填写有效的邮箱地址"));
            }
            request.setEmail(email);
            request.setSortOrder(sortOrder(cells.get(5), row));
            request.setStatus(status(cells.get(6), row));
            rows.add(new DeptImportBatch.Row(row, parent, request));
        }

        @Override
        public void doAfterAllAnalysed(AnalysisContext context) {
        }

        private static boolean matchesHeader(int column, String label) {
            return HEADERS.get(column).equals(label) || column == LEADER_COLUMN && "负责人".equals(label);
        }

        private static boolean hasExtraColumn(Map<Integer, ReadCellData<?>> cells) {
            return cells.entrySet().stream().anyMatch(cell -> cell.getKey() >= HEADERS.size() && !isBlank(cell.getValue()));
        }

        private static boolean isBlank(ReadCellData<?> cell) {
            return cell == null || cell.getFormulaData() == null && (cell.getType() == CellDataTypeEnum.EMPTY
                    || cell.getType() == CellDataTypeEnum.STRING && (cell.getStringValue() == null || cell.getStringValue().isBlank()));
        }

        private String text(ReadCellData<?> cell, int row, String field, int maxLength, boolean required) {
            if (isBlank(cell)) {
                if (required) {
                    errors.add(new RowError(row, field, "请填写部门名称"));
                }
                return null;
            }
            if (cell.getFormulaData() != null || cell.getType() != CellDataTypeEnum.STRING) {
                errors.add(new RowError(row, field, PHONE.equals(field) ? "请设为文本格式后重新填写联系电话" : "请填写文本值"));
                return null;
            }
            String value = cell.getStringValue().strip();
            if (value.codePointCount(0, value.length()) > maxLength) {
                errors.add(new RowError(row, field, "最多填写 " + maxLength + " 个字符"));
                return null;
            }
            return value;
        }

        private List<String> parentPath(ReadCellData<?> cell, int row) {
            if (isBlank(cell)) {
                return List.of();
            }
            // 祖级字段最多 500 字符。每段至少需要逗号及一位 ID，每个部门名称最多 50 个字符。
            String value = text(cell, row, PARENT, 250 * 101, false);
            if (value == null) {
                return null;
            }
            try {
                return splitPath(value);
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(row, PARENT, "请填写完整的上级路径，各级部门以 / 分隔"));
                return null;
            }
        }

        private Integer sortOrder(ReadCellData<?> cell, int row) {
            if (isBlank(cell)) {
                return 0;
            }
            try {
                if (cell.getFormulaData() == null) {
                    int value = switch (cell.getType()) {
                        case NUMBER -> cell.getNumberValue().intValueExact();
                        case STRING -> Integer.parseInt(cell.getStringValue().strip());
                        default -> -1;
                    };
                    if (value >= 0) {
                        return value;
                    }
                }
            } catch (ArithmeticException | NumberFormatException ignored) {
                // 非整数、超界或非数字单元格统一反馈该行的排序错误。
            }
            errors.add(new RowError(row, SORT, "请填写 0 至 2147483647 的整数"));
            return null;
        }

        private Integer status(ReadCellData<?> cell, int row) {
            if (isBlank(cell)) {
                return 1;
            }
            if (cell.getFormulaData() == null && cell.getType() == CellDataTypeEnum.NUMBER) {
                if (cell.getNumberValue().signum() == 0) {
                    return 0;
                }
                if (cell.getNumberValue().compareTo(BigDecimal.ONE) == 0) {
                    return 1;
                }
            }
            if (cell.getFormulaData() == null && cell.getType() == CellDataTypeEnum.STRING) {
                String value = cell.getStringValue().strip();
                if ("0".equals(value) || "1".equals(value)) {
                    return Integer.valueOf(value);
                }
                boolean disabled = value.equals(statusLabels.get("0"));
                boolean enabled = value.equals(statusLabels.get("1"));
                if (disabled != enabled) {
                    return enabled ? 1 : 0;
                }
            }
            errors.add(new RowError(row, STATUS, "请填写字典中的有效状态标签，或使用 1（启用）、0（禁用）"));
            return null;
        }
    }

    /** 路径以 / 分隔，反斜杠只用于转义字面斜杠和反斜杠。 */
    private static List<String> splitPath(String value) {
        List<String> parts = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            if (current == '/') {
                appendSegment(parts, segment);
            } else if (current == '\\') {
                index++;
                if (index >= value.length() || (value.charAt(index) != '/' && value.charAt(index) != '\\')) {
                    throw new IllegalArgumentException();
                }
                segment.append(value.charAt(index));
            } else {
                segment.append(current);
            }
        }
        appendSegment(parts, segment);
        return List.copyOf(parts);
    }

    private static void appendSegment(List<String> parts, StringBuilder segment) {
        String name = segment.toString().strip();
        if (name.isEmpty() || name.codePointCount(0, name.length()) > 50) {
            throw new IllegalArgumentException();
        }
        parts.add(name);
        segment.setLength(0);
    }
}
