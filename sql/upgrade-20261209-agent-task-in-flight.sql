-- 增加后台任务的在途步骤标记。先停旧版工作节点，再对当前库执行。
-- 首次添加的旧记录保留 NULL，过期的旧运行需确认后再手动重试。
SET @agent_task_step_sql = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_task' AND COLUMN_NAME = 'step_in_flight'
    ),
    'SELECT 1',
    'ALTER TABLE ai_agent_task ADD COLUMN step_in_flight TINYINT DEFAULT NULL COMMENT ''已发出步骤未保存结果，NULL 表示旧版未知'''
);
PREPARE agent_task_step FROM @agent_task_step_sql;
EXECUTE agent_task_step;
DEALLOCATE PREPARE agent_task_step;

ALTER TABLE ai_agent_task ALTER COLUMN step_in_flight SET DEFAULT 0;
