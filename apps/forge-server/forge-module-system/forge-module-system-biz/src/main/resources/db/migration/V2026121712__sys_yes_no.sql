-- 为字典管理的系统内置列补充通用是否标记。无参数，在当前业务库写入 sys_dict_type 和 sys_dict_data。
-- 按编码匹配，保留已有字典项的标签和样式，重复执行不新增重复项。
START TRANSACTION;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system, remark)
VALUES ('是否标记', 'sys_yes_no', 1, 1, '通用是否标记');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT t.dict_type, v.title, v.val, v.seq, v.style, 1
FROM sys_dict_type t
CROSS JOIN (
    SELECT '是' title, '1' val, 1 seq, 'primary' style
    UNION ALL SELECT '否', '0', 2, 'info'
) v
WHERE t.dict_type = 'sys_yes_no' AND t.is_system = 1 AND t.deleted = 0
  AND NOT EXISTS (
    SELECT 1 FROM sys_dict_data d
    WHERE d.dict_type = t.dict_type AND d.dict_value = v.val AND d.deleted = 0
  );

COMMIT;
