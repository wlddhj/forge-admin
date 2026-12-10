package com.forge.modules.system.service.dept;

import com.forge.modules.system.dto.dept.DeptImportResult;
import com.forge.modules.system.dto.dept.DeptImportResult.RowError;
import com.forge.modules.system.entity.SysDept;
import com.forge.modules.system.entity.SysUser;
import com.forge.modules.system.service.dept.DeptImportBatch.Row;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 校验租户内的部门层级，得到可按上级优先执行的新增顺序。 */
public final class DeptImportPlan {

    /** 部门表中祖级列表的字符上限。 */
    public static final int MAX_ANCESTORS_LENGTH = 500;

    private final int totalRows;
    private final List<ResolvedRow> orderedRows = new ArrayList<>();
    private final List<RowError> errors;
    private final Set<Integer> invalidRows = new HashSet<>();
    private final Map<String, SysUser> leadersByUsername;

    private DeptImportPlan(DeptImportBatch batch, Map<String, SysUser> leadersByUsername) {
        totalRows = batch.rows().size();
        this.leadersByUsername = leadersByUsername;
        errors = new ArrayList<>(batch.errors());
        errors.forEach(error -> invalidRows.add(error.rowNumber()));
    }

    /**
     * 对当前租户的非删除部门和工作簿数据进行同一套路径校验。
     *
     * @param batch 已解析的导入文件
     * @param existingDepartments 操作租户的部门快照
     * @param leadersByUsername 已按操作租户和启用状态过滤的负责人账号
     * @return 含写入顺序与错误的校验结果
     */
    public static DeptImportPlan resolve(DeptImportBatch batch, List<SysDept> existingDepartments,
                                         Map<String, SysUser> leadersByUsername) {
        DeptImportPlan plan = new DeptImportPlan(batch, leadersByUsername);
        Map<ChildKey, List<SysDept>> children = indexChildren(existingDepartments);
        Map<List<String>, List<Row>> rowsByPath = new LinkedHashMap<>();
        for (Row row : batch.rows()) {
            String username = row.request().getLeader();
            if (username != null && !leadersByUsername.containsKey(username)) {
                plan.addError(row, DeptImportExcel.LEADER, "请输入当前租户已启用的登录账号");
            }
            if (row.request().getDeptName() != null && row.parentPath() != null) {
                List<String> path = new ArrayList<>(row.parentPath());
                path.add(row.request().getDeptName());
                rowsByPath.computeIfAbsent(path, key -> new ArrayList<>()).add(row);
            }
        }

        Map<List<String>, ResolvedRow> resolvedByPath = new HashMap<>();
        // 工作簿中的上级总比子级少一段，按深度处理可兼容任意原始行序。
        rowsByPath.entrySet().stream().sorted(Comparator.comparingInt(entry -> entry.getKey().size()))
                .forEach(entry -> {
                    List<Row> matches = entry.getValue();
                    if (matches.size() > 1) {
                        matches.forEach(row -> plan.addError(row, DeptImportExcel.NAME, "文件中存在重复的部门路径"));
                        return;
                    }
                    plan.resolveRow(matches.getFirst(), entry.getKey(), children, resolvedByPath, rowsByPath);
                });
        return plan;
    }

    /** @return 通过校验、以上级部门优先排列的数据行 */
    public List<ResolvedRow> orderedRows() {
        return List.copyOf(orderedRows);
    }

    /** @return 所有非空数据行均通过校验时为 true */
    public boolean isValid() {
        return errors.isEmpty();
    }

    /** 生成当前校验结果，createdCount 只由成功执行的写入流程提供。 */
    public DeptImportResult result(Long tenantId, int createdCount) {
        List<RowError> sortedErrors = errors.stream().sorted(Comparator.comparingInt(RowError::rowNumber)).toList();
        return new DeptImportResult(tenantId, totalRows, totalRows - invalidRows.size(), createdCount, sortedErrors);
    }

    /** 记录取到实际自增 ID 后才发现的祖级超限，供事务外返回零新增结果。 */
    public DeptImportResult ancestorLimitResult(Long tenantId, Row row) {
        addError(row, DeptImportExcel.PARENT, "部门层级过深，祖级列表超过 500 个字符");
        return result(tenantId, 0);
    }

    /** 已解析的导入行。两个父级引用均为空时表示顶级部门，leader 为空时表示未设置负责人。 */
    public record ResolvedRow(Row row, SysDept existingParent, ResolvedRow importedParent, int minAncestorsLength,
                              SysUser leader) {
    }

    private void resolveRow(Row row, List<String> path, Map<ChildKey, List<SysDept>> children,
                            Map<List<String>, ResolvedRow> resolvedByPath, Map<List<String>, List<Row>> rowsByPath) {
        List<String> parentPath = row.parentPath();
        ExistingParent existing = findParent(parentPath, children);
        if (existing.error() != null) {
            addError(row, DeptImportExcel.PARENT, existing.error());
            return;
        }
        ResolvedRow importedParent = resolvedByPath.get(parentPath);
        if (existing.missing() && importedParent == null) {
            addError(row, DeptImportExcel.PARENT, rowsByPath.containsKey(parentPath)
                    ? "请先修正文件中对应的上级部门行" : "上级部门不存在，请检查路径或补充上级部门行");
            return;
        }

        SysDept existingParent = existing.dept();
        if (!existing.missing()) {
            long parentId = existingParent == null ? 0 : existingParent.getId();
            if (children.containsKey(new ChildKey(parentId, row.request().getDeptName()))) {
                addError(row, DeptImportExcel.NAME, "同路径的部门已存在");
                return;
            }
        }

        int minLength = existing.ancestorsLength();
        if (importedParent != null) {
            // 批内上级的自增 ID 暂未分配，校验可确定的下限，写入前复核实际长度。
            minLength = importedParent.minAncestorsLength() + 2;
        }
        if (minLength > MAX_ANCESTORS_LENGTH) {
            addError(row, DeptImportExcel.PARENT, "部门层级过深，祖级列表超过 500 个字符");
        }
        if (!invalidRows.contains(row.rowNumber())) {
            String username = row.request().getLeader();
            SysUser leader = username == null ? null : leadersByUsername.get(username);
            ResolvedRow resolved = new ResolvedRow(row, existingParent, importedParent, minLength, leader);
            orderedRows.add(resolved);
            resolvedByPath.put(path, resolved);
        }
    }

    private void addError(Row row, String field, String message) {
        errors.add(new RowError(row.rowNumber(), field, message));
        invalidRows.add(row.rowNumber());
    }

    private static ExistingParent findParent(List<String> path, Map<ChildKey, List<SysDept>> children) {
        SysDept parent = null;
        StringBuilder ancestors = new StringBuilder("0");
        for (String name : path) {
            long parentId = parent == null ? 0 : parent.getId();
            List<SysDept> matches = children.get(new ChildKey(parentId, name));
            if (matches == null) {
                return new ExistingParent(null, true, 0, null);
            }
            if (matches.size() > 1) {
                return new ExistingParent(null, false, 0, "上级路径匹配多个部门，请先消除同级重名");
            }
            parent = matches.getFirst();
            if (!ancestors.toString().equals(parent.getAncestors())) {
                return new ExistingParent(null, false, 0, "上级部门的祖级数据不一致，请先修复部门层级");
            }
            ancestors.append(',').append(parent.getId());
        }
        return new ExistingParent(parent, false, ancestors.length(), null);
    }

    private static Map<ChildKey, List<SysDept>> indexChildren(List<SysDept> existingDepartments) {
        Map<ChildKey, List<SysDept>> children = new HashMap<>();
        for (SysDept dept : existingDepartments) {
            if (dept.getParentId() != null && dept.getDeptName() != null) {
                ChildKey key = new ChildKey(dept.getParentId(), dept.getDeptName().strip());
                children.computeIfAbsent(key, ignored -> new ArrayList<>()).add(dept);
            }
        }
        return children;
    }

    private record ChildKey(long parentId, String name) {
    }

    private record ExistingParent(SysDept dept, boolean missing, int ancestorsLength, String error) {
    }
}
