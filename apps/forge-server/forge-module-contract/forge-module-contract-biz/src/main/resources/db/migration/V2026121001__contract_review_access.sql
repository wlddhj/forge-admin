-- 为当前库安装合同评审按钮权限和风险级别字典。先初始化合同模块菜单。
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, sort_order, menu_type, permission, visible)
SELECT 'AI 合同评审', parent.id, '', '', 8, 2, 'contract:contract:review', 1
FROM sys_menu parent
WHERE parent.permission = 'contract:contract:list' AND parent.menu_type = 1 AND parent.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission = 'contract:contract:review' AND deleted = 0);

-- 默认授予超管。其他角色由管理员在已有合同查看权限基础上按需授权。
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE permission = 'contract:contract:review' AND deleted = 0;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, is_system)
VALUES ('合同评审风险等级', 'contract_review_level', 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class)
SELECT 'contract_review_level', levels.label, levels.code, levels.order_no, levels.style
FROM (
    SELECT '高风险' AS label, 'HIGH' AS code, 1 AS order_no, 'danger' AS style
    UNION ALL SELECT '中风险', 'MEDIUM', 2, 'warning'
    UNION ALL SELECT '低风险', 'LOW', 3, 'info'
) levels
WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data
    WHERE dict_type = 'contract_review_level' AND dict_value = levels.code AND deleted = 0
);
