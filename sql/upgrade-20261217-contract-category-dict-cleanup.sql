-- 无参数，在当前业务库完成合同分类树迁移后执行，逻辑删除已停用的内置合同分类字典及其字典项。
-- 只更新两张字典表，保留 ct_category、合同模板和合同。左连接兼容空字典和已删类型的残留项，可重复执行。
UPDATE sys_dict_type t
LEFT JOIN sys_dict_data d ON d.dict_type = t.dict_type AND d.deleted = 0
SET t.deleted = 1, d.deleted = 1
WHERE t.dict_type = 'contract_category' AND t.is_system = 1 AND t.status = 0
  AND (t.deleted = 0 OR d.id IS NOT NULL);
