-- 5A-2 统一任务中心。无参数，在已升级 5A-1 的当前业务库执行，可重复运行。
-- 为业务运行增加可空所属任务编号及查询索引，登记来源和状态字典、菜单与内置平台角色授权。
-- 不修改历史运行归属，既有的失败关联仍使用 ai_agent_task.run_id，不能按时间或名称推断。
SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='parent_task_id'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN parent_task_id BIGINT DEFAULT NULL COMMENT ''所属业务长任务编号，独立运行和调度运行为空'' AFTER conversation_id');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND INDEX_NAME='idx_parent_task'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD INDEX idx_parent_task (tenant_id, parent_task_id, user_id, id)');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

SET @center_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_task' AND INDEX_NAME='idx_task_run'), 'SELECT 1',
    'ALTER TABLE ai_agent_task ADD INDEX idx_task_run (tenant_id, run_id, user_id)');
PREPARE center_stmt FROM @center_ddl;
EXECUTE center_stmt;
DEALLOCATE PREPARE center_stmt;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('AI 任务来源', 'ai_task_source', 1, 1), ('AI 任务状态', 'ai_task_state', 1, 1);
INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT d.kind, d.title, d.val, d.seq, d.style, 1 FROM (
    SELECT 'ai_task_source' kind, '业务任务' title, 'TASK' val, 1 seq, 'primary' style
    UNION ALL SELECT 'ai_task_source', 'BOT 巡检', 'BOT', 2, 'success'
    UNION ALL SELECT 'ai_task_source', '定时任务', 'JOB', 3, 'warning'
    UNION ALL SELECT 'ai_task_source', '智能体运行', 'AGENT', 4, 'primary'
    UNION ALL SELECT 'ai_task_source', '团队运行', 'TEAM', 5, 'primary'
    UNION ALL SELECT 'ai_task_source', '人工待办', 'TODO', 6, 'warning'
    UNION ALL SELECT 'ai_task_state', '排队中', 'QUEUED', 1, 'info'
    UNION ALL SELECT 'ai_task_state', '执行中', 'RUNNING', 2, 'primary'
    UNION ALL SELECT 'ai_task_state', '待审批', 'WAITING_APPROVAL', 3, 'warning'
    UNION ALL SELECT 'ai_task_state', '已完成', 'SUCCEEDED', 4, 'success'
    UNION ALL SELECT 'ai_task_state', '执行失败', 'FAILED', 5, 'danger'
    UNION ALL SELECT 'ai_task_state', '结果校验失败', 'INVALID_OUTPUT', 6, 'danger'
    UNION ALL SELECT 'ai_task_state', '已取消', 'CANCELLED', 7, 'info'
    UNION ALL SELECT 'ai_task_state', '已跳过', 'SKIPPED', 8, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = d.kind AND e.dict_value = d.val AND e.deleted = 0
);

-- 编号被占用时自动分配，不改变租户套餐、普通角色或同名自定义菜单。
INSERT INTO sys_menu (id, menu_name, parent_id, route_path, component_path, icon, sort_order, menu_type,
                      permission, status, visible, is_external, is_cached)
SELECT IF(EXISTS(SELECT 1 FROM sys_menu WHERE id = 386), NULL, 386), '任务中心', p.id, '/ai/task-center',
       '/views/ai/task-center/index', 'List', 0, 1, 'ai:task-center:query', 1, 1, 0, 0
FROM sys_menu p WHERE p.id = 300 AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
  AND NOT EXISTS (SELECT 1 FROM sys_menu WHERE route_path = '/ai/task-center' OR permission = 'ai:task-center:query');

-- 仅将默认应用中心排在新入口前，保留自定义排序和智能对话的默认首页。
UPDATE sys_menu a JOIN sys_menu t ON t.parent_id = a.parent_id AND t.route_path = '/ai/task-center'
    AND t.permission = 'ai:task-center:query' AND t.component_path = '/views/ai/task-center/index' AND t.deleted = 0
SET a.sort_order = -1
WHERE a.parent_id = 300 AND a.route_path = '/ai/application' AND a.permission = 'ai:application:query'
  AND a.component_path = '/views/ai/application/index' AND a.sort_order = 0 AND a.deleted = 0;

INSERT IGNORE INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r INNER JOIN sys_menu m ON m.parent_id = 300 AND m.menu_type = 1 AND m.deleted = 0
INNER JOIN sys_menu p ON p.id = m.parent_id AND p.route_path = '/ai' AND p.menu_type = 0 AND p.deleted = 0
WHERE r.id = 1 AND r.role_code = 'SUPER_ADMIN' AND r.deleted = 0
  AND m.route_path = '/ai/task-center' AND m.permission = 'ai:task-center:query'
  AND m.component_path = '/views/ai/task-center/index';
