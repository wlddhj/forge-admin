-- 6D Agent 工具审批策略。无参数，在已完成 6C 的目标库执行，需 ALTER 以及字典写入权限。
-- 只向白名单、待办增加可空字段和查询索引，补齐展示字典。重复执行不会覆盖现有授权或授予历史审批复用资格。
SET @agent_approval_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'ai_agent_access' AND COLUMN_NAME = 'approval_json'), 'SELECT 1',
    'ALTER TABLE ai_agent_access ADD COLUMN approval_json JSON DEFAULT NULL COMMENT ''工具审批策略，空值沿用平台默认''');
PREPARE agent_approval_stmt FROM @agent_approval_ddl;
EXECUTE agent_approval_stmt;
DEALLOCATE PREPARE agent_approval_stmt;

SET @agent_approval_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'ai_agent_todo' AND COLUMN_NAME = 'approval_scope'), 'SELECT 1',
    'ALTER TABLE ai_agent_todo ADD COLUMN approval_scope CHAR(64) DEFAULT NULL COMMENT ''首次审批的会话、工具和授权版本指纹''');
PREPARE agent_approval_stmt FROM @agent_approval_ddl;
EXECUTE agent_approval_stmt;
DEALLOCATE PREPARE agent_approval_stmt;

SET @agent_approval_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME = 'ai_agent_todo' AND INDEX_NAME = 'idx_agent_approval_scope'), 'SELECT 1',
    'ALTER TABLE ai_agent_todo ADD INDEX idx_agent_approval_scope (tenant_id, approval_scope, status, deleted)');
PREPARE agent_approval_stmt FROM @agent_approval_ddl;
EXECUTE agent_approval_stmt;
DEALLOCATE PREPARE agent_approval_stmt;

INSERT IGNORE INTO sys_dict_type (dict_name, dict_type, status, is_system)
VALUES ('Agent 工具审批策略', 'ai_tool_approval', 1, 1);

INSERT INTO sys_dict_data (dict_type, dict_label, dict_value, dict_sort, list_class, status)
SELECT 'ai_tool_approval', d.label, d.val, d.seq, d.style, 1 FROM (
    SELECT '免审批' label, 'NONE' val, 1 seq, 'success' style
    UNION ALL SELECT '首次审批', 'FIRST', 2, 'primary'
    UNION ALL SELECT '每次审批', 'ALWAYS', 3, 'warning'
    UNION ALL SELECT '强制审批', 'REQUIRED', 4, 'danger'
    UNION ALL SELECT '禁止调用', 'DENY', 5, 'info'
) d WHERE NOT EXISTS (
    SELECT 1 FROM sys_dict_data e WHERE e.dict_type = 'ai_tool_approval' AND e.dict_value = d.val AND e.deleted = 0
);
