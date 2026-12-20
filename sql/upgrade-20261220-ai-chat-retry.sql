-- 6F-3 为 ai_agent_run 记录本人主动重试的原运行编号。无参数，在目标业务库执行，可重复升级。
-- 原运行主键全局唯一。每个原运行只允许插入一条重试，普通运行保留 NULL，可继续对失败的新运行重试。
SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND COLUMN_NAME='retry_of_run_id'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN retry_of_run_id BIGINT DEFAULT NULL COMMENT ''主动重试的原对话运行编号，普通运行为空'' AFTER conversation_id');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF(EXISTS(SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_agent_run' AND INDEX_NAME='uk_retry_of_run_id'), 'SELECT 1',
    'ALTER TABLE ai_agent_run ADD UNIQUE KEY uk_retry_of_run_id (retry_of_run_id)');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
