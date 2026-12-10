-- 在当前库为后台任务添加任务和步骤硬时限。先应用通用后台任务及在途标记迁移。
-- 已运行记录沿用原租约恢复规则，新领取任务才初始化硬截止时间。
SET @agent_task_deadline_sql = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_task' AND COLUMN_NAME = 'deadline_time'
), 'SELECT 1', 'ALTER TABLE ai_agent_task ADD COLUMN deadline_time DATETIME DEFAULT NULL COMMENT ''本轮任务硬截止时间''');
PREPARE agent_task_deadline FROM @agent_task_deadline_sql;
EXECUTE agent_task_deadline;
DEALLOCATE PREPARE agent_task_deadline;

SET @agent_task_step_deadline_sql = IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_task' AND COLUMN_NAME = 'step_deadline_time'
), 'SELECT 1', 'ALTER TABLE ai_agent_task ADD COLUMN step_deadline_time DATETIME DEFAULT NULL COMMENT ''当前步骤硬截止时间''');
PREPARE agent_task_step_deadline FROM @agent_task_step_deadline_sql;
EXECUTE agent_task_step_deadline;
DEALLOCATE PREPARE agent_task_step_deadline;
