-- 7B-2.1 AI 自动化中心。无参数，在已完成 AI 菜单分组和 7B-2 的当前业务库执行。
-- 只新增菜单、首次安装时的内置超级管理员入口和计划类型字典。保留原角色、套餐、调度与业务数据。
-- 路由、组件或权限冲突时不借用其他页面的授权。重复执行不会重新授予已撤销的入口。
SET @automation_parent = (
    SELECT MIN(g.id) FROM sys_menu g
    JOIN sys_menu root ON root.id=g.parent_id AND root.route_path='/ai' AND root.menu_type=0 AND root.deleted=0
    WHERE g.route_path='/ai/automation' AND g.menu_type=0 AND g.deleted=0 HAVING COUNT(*)=1
);
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT 'AI 自动化中心', @automation_parent, '/ai/automation-center', '/views/ai/automation-center/index',
       'Timer', 0, 1, 'ai:automation:query', 1, 1, 0, 0
WHERE @automation_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM sys_menu WHERE route_path='/ai/automation-center'
        OR component_path='/views/ai/automation-center/index' OR permission='ai:automation:query'
);
SET @automation_menu = IF(ROW_COUNT()=1, LAST_INSERT_ID(), NULL);
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r JOIN sys_menu m ON m.id=@automation_menu AND m.deleted=0
WHERE r.deleted=0 AND r.id=1 AND r.role_code='SUPER_ADMIN' AND m.parent_id=@automation_parent
    AND m.permission='ai:automation:query' AND m.route_path='/ai/automation-center'
    AND NOT EXISTS (SELECT 1 FROM sys_role_menu rm WHERE rm.role_id=r.id AND rm.menu_id=m.id);

-- 调度状态复用 ai_bot_state 的 ACTIVE 和 PAUSED，仅将计划类型与执行流水来源区分。
INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 自动化类型', 'ai_automation_kind', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_automation_kind', d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT '指令任务' title, 'AGENT' val, 1 seq, 'primary' style
    UNION ALL SELECT '团队任务', 'TEAM', 2, 'warning'
    UNION ALL SELECT 'BOT 巡检', 'BOT', 3, 'success'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.deleted=0 AND e.dict_type='ai_automation_kind' AND e.dict_value=d.val
);
