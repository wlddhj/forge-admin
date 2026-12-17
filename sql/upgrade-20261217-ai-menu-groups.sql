-- AI 管理菜单分组。无参数，在已安装 AI 模块的当前库执行，可重复运行。
-- 仅调整 sys_menu，按现有页面补齐 sys_role_menu 与 sys_tenant_package_menu 的目录关联。
-- 保留页面编号、路径、权限码、启停与可见性。旧库缺少用量统计时只登记页面，不自动授权。
START TRANSACTION;

-- 新库使用 380 至 383。旧库预留编号被占用时由数据库分配新编号，不复用其他菜单。
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission)
SELECT IF(taken.id IS NULL, d.id, NULL), d.title, root.id, d.route, 'Layout', d.icon, d.seq, 0, NULL
FROM sys_menu root CROSS JOIN (
    SELECT 380 id, '智能体与自动化' title, '/ai/automation' route, 'Connection' icon, 3 seq
    UNION ALL SELECT 381, '知识与技能', '/ai/knowledge', 'FolderOpened', 4
    UNION ALL SELECT 382, '运行监控', '/ai/monitor', 'DataLine', 5
    UNION ALL SELECT 383, '平台设置', '/ai/settings', 'Setting', 6
) d
LEFT JOIN sys_menu taken ON taken.id = d.id
WHERE root.id = 300 AND root.parent_id = 0 AND root.route_path = '/ai' AND root.menu_type = 0 AND root.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.route_path = d.route);

-- 仅使用 AI 根目录下唯一且不带权限码的标准目录。路由冲突、目录删除时保留原页面位置。
DROP TEMPORARY TABLE IF EXISTS tmp_ai_menu_groups;
CREATE TEMPORARY TABLE tmp_ai_menu_groups AS
SELECT g.route_path, MIN(g.id) AS id
FROM sys_menu root JOIN sys_menu g ON g.parent_id = root.id OR g.id = root.id
WHERE root.id = 300 AND root.parent_id = 0 AND root.route_path = '/ai' AND root.menu_type = 0 AND root.deleted = 0
  AND g.menu_type = 0 AND g.component_path = 'Layout' AND g.deleted = 0 AND COALESCE(g.permission, '') = ''
  AND (g.id = root.id OR (g.route_path, g.menu_name) IN (
      ('/ai/automation', '智能体与自动化'), ('/ai/knowledge', '知识与技能'),
      ('/ai/monitor', '运行监控'), ('/ai/settings', '平台设置')))
GROUP BY g.route_path HAVING COUNT(*) = 1;

-- 历史用量统计由独立脚本生成，编号不固定。已有同路由或同权限的数据（包括软删除）不重复创建。
INSERT INTO sys_menu (menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type, permission, is_cached)
SELECT '用量统计', g.id, '/ai/usage', '/views/ai/usage/index', 'DataAnalysis', 2, 1, 'ai:usage:query', 1
FROM tmp_ai_menu_groups g WHERE g.route_path = '/ai/monitor'
  AND NOT EXISTS (SELECT 1 FROM sys_menu m WHERE m.route_path = '/ai/usage' OR m.permission = 'ai:usage:query');

-- 智能体管理、运行历史和人工待办共用权限码，必须同时核对路由和组件。只替换旧版默认标题。
UPDATE sys_menu m JOIN (
    SELECT '/ai/chat' route, 'ai:chat:list' perm, '/ai' folder, 1 seq, '智能对话' old_title, '智能对话' title
    UNION ALL SELECT '/ai/agent/todo', 'ai:agent:list', '/ai', 2, '人工待办', '人工待办'
    UNION ALL SELECT '/ai/agent/config', 'ai:agent:list', '/ai/automation', 1, 'Agent管理', '智能体管理'
    UNION ALL SELECT '/ai/agent-team', 'ai:team:query', '/ai/automation', 2, 'Agent团队', '智能体团队'
    UNION ALL SELECT '/ai/agent/job', 'ai:agent:job:list', '/ai/automation', 3, 'Agent任务', '定时任务'
    UNION ALL SELECT '/ai/bot', 'ai:bot:query', '/ai/automation', 4, 'BOT 巡检', 'BOT 巡检'
    UNION ALL SELECT '/ai/document', 'ai:document:list', '/ai/knowledge', 1, '文档管理', '文档管理'
    UNION ALL SELECT '/ai/tenant-skill', 'ai:tenant-skill:query', '/ai/knowledge', 2, '租户技能', '租户技能'
    UNION ALL SELECT '/ai/skill', 'ai:skill:query', '/ai/knowledge', 3, '技能中心', '平台技能'
    UNION ALL SELECT '/ai/agent/run', 'ai:agent:list', '/ai/monitor', 1, '运行历史', '运行历史'
    UNION ALL SELECT '/ai/usage', 'ai:usage:query', '/ai/monitor', 2, '用量统计', '用量统计'
    UNION ALL SELECT '/ai/model', 'ai:model:list', '/ai/settings', 1, '模型配置', '模型配置'
    UNION ALL SELECT '/ai/sql-whitelist', 'ai:sql-whitelist:list', '/ai/settings', 2, 'SQL白名单', 'SQL 白名单'
) d ON m.route_path = d.route AND m.permission = d.perm AND m.component_path = CONCAT('/views', d.route, '/index')
JOIN tmp_ai_menu_groups g ON g.route_path = d.folder
SET m.parent_id = g.id, m.sort_order = d.seq, m.menu_name = IF(m.menu_name = d.old_title, d.title, m.menu_name)
WHERE m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0;

-- 分别从角色和套餐已授权的页面向上补目录，不能由目录向下推导任何页面或按钮权限。
INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT r.role_id, g.id FROM sys_role_menu r
JOIN sys_menu p ON p.id = r.menu_id AND p.menu_type = 1 AND p.deleted = 0
JOIN tmp_ai_menu_groups g ON g.id = p.parent_id AND g.id <> 300;

INSERT IGNORE INTO sys_tenant_package_menu (tenant_package_id, menu_id)
SELECT DISTINCT t.tenant_package_id, g.id FROM sys_tenant_package_menu t
JOIN sys_menu p ON p.id = t.menu_id AND p.menu_type = 1 AND p.deleted = 0
JOIN tmp_ai_menu_groups g ON g.id = p.parent_id AND g.id <> 300;

DROP TEMPORARY TABLE tmp_ai_menu_groups;
COMMIT;
