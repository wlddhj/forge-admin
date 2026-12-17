-- 评测场景已改由业务 Agent 提供。无参数，在当前业务库逻辑删除旧的内置场景字典及字典项。
-- 只处理内置类型。左连接兼容已清空的字典，也清理类型已删除但仍有效的字典项。可重复执行。
UPDATE sys_dict_type t
LEFT JOIN sys_dict_data d ON d.dict_type = t.dict_type AND d.deleted = 0
SET t.deleted = 1, d.deleted = 1
WHERE t.dict_type = 'ai_evaluation_scenario' AND t.is_system = 1
  AND (t.deleted = 0 OR d.id IS NOT NULL);
