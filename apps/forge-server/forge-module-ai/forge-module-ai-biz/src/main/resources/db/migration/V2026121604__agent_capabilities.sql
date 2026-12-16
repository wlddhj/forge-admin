-- 2A Agent 能力配置。无参数，需先完成 1C 升级。仅在当前库增加试跑按钮并关联角色 1。
-- 生效能力沿用 Agent 查询权限，草稿预览另需编辑权限。试跑会调用模型，须另行分配执行和试跑权限。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, status, visible, is_external, is_cached) VALUES
(364, 'Agent 只读试跑', 331, '', '', '', 3, 2, 'ai:agent:trial', 1, 1, 0, 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT 1, id FROM sys_menu WHERE id = 364 AND parent_id = 331 AND deleted = 0 AND permission = 'ai:agent:trial';
