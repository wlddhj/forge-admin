-- 使历史步骤表与 AiAgentRunStep 的 error 列映射一致，保留已有错误信息。
-- 需要先执行 AI 模块初始化脚本，在当前数据库执行，可重复执行。
SET @agent_step_has_error = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_run_step' AND COLUMN_NAME = 'error'
);

SET @agent_step_has_legacy_error = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_run_step' AND COLUMN_NAME = 'error_msg'
);

SET @agent_step_error_sql = CASE
    WHEN @agent_step_has_error AND @agent_step_has_legacy_error THEN
        'UPDATE ai_agent_run_step SET `error` = error_msg WHERE `error` IS NULL AND error_msg IS NOT NULL'
    WHEN @agent_step_has_error THEN 'SELECT 1'
    WHEN @agent_step_has_legacy_error THEN
        'ALTER TABLE ai_agent_run_step RENAME COLUMN error_msg TO `error`'
    ELSE
        'ALTER TABLE ai_agent_run_step ADD COLUMN `error` VARCHAR(500) DEFAULT NULL COMMENT ''错误信息'''
END;

PREPARE agent_step_error FROM @agent_step_error_sql;
EXECUTE agent_step_error;
DEALLOCATE PREPARE agent_step_error;
