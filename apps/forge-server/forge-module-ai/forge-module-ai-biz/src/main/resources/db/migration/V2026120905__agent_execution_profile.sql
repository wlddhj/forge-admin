-- 保存业务 Agent 的阶段、提示版本、预算与失败分类，不存储提示正文。
SET @agent_profile_sql = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_run' AND COLUMN_NAME = 'execution_profile'
    ),
    'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN execution_profile TEXT COMMENT ''本轮阶段、提示版本和预算快照'''
);
PREPARE agent_profile FROM @agent_profile_sql;
EXECUTE agent_profile;
DEALLOCATE PREPARE agent_profile;

SET @agent_failure_sql = IF(
    EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_run' AND COLUMN_NAME = 'failure_code'
    ),
    'SELECT 1',
    'ALTER TABLE ai_agent_run ADD COLUMN failure_code VARCHAR(32) DEFAULT NULL COMMENT ''业务 Agent 失败分类'''
);
PREPARE agent_failure FROM @agent_failure_sql;
EXECUTE agent_failure;
DEALLOCATE PREPARE agent_failure;

-- 提高流程诊断的旧默认总时限，保留设置成其他时限的配置。
UPDATE ai_agent_config
SET timeout_seconds = 35
WHERE agent_code = 'workflow-callback-diagnosis' AND execution_mode = 'BUSINESS'
  AND timeout_seconds = 15 AND deleted = 0;
