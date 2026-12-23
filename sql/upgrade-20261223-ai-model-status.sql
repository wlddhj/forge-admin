-- 为模型配置页补充启停和连接状态标签。无参数，在目标库执行，仅写入 sys_dict_type 和 sys_dict_data。
-- 保留已配置的标签和颜色，重复执行只补齐缺失项。
START TRANSACTION;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system, remark) VALUES
('AI模型启停状态', 'ai_model_status', 1, 1, '模型的人工启停状态'),
('AI模型连接状态', 'ai_model_health_status', 1, 1, '模型的连接探测结果');

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT t.dict_type, d.title, d.val, d.seq, d.style, 1
FROM (
    SELECT 'ai_model_status' kind, '启用' title, '1' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_model_status', '停用', '0', 2, 'info'
    UNION ALL SELECT 'ai_model_health_status', '正常', '1', 1, 'success'
    UNION ALL SELECT 'ai_model_health_status', '异常', '2', 2, 'danger'
    UNION ALL SELECT 'ai_model_health_status', '未探测', '0', 3, 'warning'
) d
JOIN sys_dict_type t ON t.dict_type = d.kind AND t.deleted = 0
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e
    WHERE e.dict_type = t.dict_type AND e.dict_value = d.val AND e.deleted = 0
);

COMMIT;
