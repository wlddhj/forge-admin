-- 7C-2 为当前业务库的团队配置增加可选分工与接收范围。无参数，可重复执行。
-- 仅新增 ai_agent_team.task_plan，不改原成员、工具权限、检查点或历史运行。全部后端节点升级后再启用。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_team' AND COLUMN_NAME='task_plan'), 'SELECT 1',
    'ALTER TABLE ai_agent_team ADD COLUMN task_plan JSON DEFAULT NULL COMMENT ''成员交付要求与上游依赖，空表示原调度方式'' AFTER supervisor_prompt');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
