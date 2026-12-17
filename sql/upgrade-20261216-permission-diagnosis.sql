-- 权限专项二期。无参数，向选定数据库的用户管理和操作日志分别添加诊断和详情按钮。
-- 仅关联平台角色，不调整账号、租户套餐或已存在的同号菜单。自定义过编号或权限的环境请核对实际关联。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT 2542, '权限诊断', p.id, 9, 2, 'system:user:diagnose', 1, 1, 0, 0
FROM sys_menu p
WHERE p.id = 2 AND p.permission = 'system:user:list' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission = 'system:user:diagnose' AND deleted = 0);

-- 详情接口和诊断中的变更记录需要独立的查询权限。只有列表权限时不能读取日志正文。
INSERT IGNORE INTO sys_menu (id, menu_name, parent_id, sort_order, menu_type, permission, status, visible, is_external, is_cached)
SELECT 2543, '操作日志详情', p.id, 1, 2, 'system:log:query', 1, 1, 0, 0
FROM sys_menu p
WHERE p.id = 9 AND p.permission = 'system:log:list' AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE permission = 'system:log:query' AND deleted = 0);

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.id IN (2542, 2543)
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.menu_type = 2 AND m.deleted = 0
  AND ((m.id = 2542 AND m.parent_id = 2 AND m.permission = 'system:user:diagnose')
    OR (m.id = 2543 AND m.parent_id = 9 AND m.permission = 'system:log:query'));
