-- Agent 底座升级。对目标业务库执行，保留现有配置和运行数据，可重复执行。
-- Agent 配置按编码全局唯一，运行和团队引用的配置 ID 保持稳定。
-- 如果试行过分租户配置，唯一键冲突会让这条原子 DDL 失败，保留原表及所有配置行。
SET @agent_config_changes = CONCAT_WS(', ',
    IF(EXISTS(SELECT 1 FROM information_schema.STATISTICS
              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_config'
                AND INDEX_NAME = 'uk_tenant_agent_code'),
       'DROP INDEX uk_tenant_agent_code', NULL),
    IF(NOT EXISTS(SELECT 1 FROM information_schema.STATISTICS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_config'
                    AND INDEX_NAME = 'uk_agent_code'),
       'ADD UNIQUE KEY uk_agent_code (agent_code)', NULL),
    IF(EXISTS(SELECT 1 FROM information_schema.COLUMNS
              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'tenant_id'),
       'DROP COLUMN tenant_id', NULL));
SET @agent_config_ddl = IF(@agent_config_changes = '', 'SELECT 1',
    CONCAT('ALTER TABLE ai_agent_config ', @agent_config_changes));
PREPARE agent_platform_stmt FROM @agent_config_ddl;
EXECUTE agent_platform_stmt;
DEALLOCATE PREPARE agent_platform_stmt;

-- 全局配置可以通过该列收窄代码定义中的业务工具范围。
SET @agent_config_tools_ddl = IF(
    NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
               AND TABLE_NAME = 'ai_agent_config' AND COLUMN_NAME = 'allowed_tools'),
    'ALTER TABLE ai_agent_config ADD COLUMN allowed_tools JSON DEFAULT NULL COMMENT ''业务工具范围(JSON数组)''',
    'SELECT 1');
PREPARE agent_platform_stmt FROM @agent_config_tools_ddl;
EXECUTE agent_platform_stmt;
DEALLOCATE PREPARE agent_platform_stmt;

-- 早期建表脚本把两列各写成了含反引号的单个列名。只在存在旧列时原位更名。
SET @agent_run_input_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
           AND TABLE_NAME = 'ai_agent_run' AND COLUMN_NAME = CONCAT('input_summary', CHAR(96), 'input_summary')),
    'ALTER TABLE ai_agent_run RENAME COLUMN `input_summary``input_summary` TO input_summary',
    'SELECT 1');
PREPARE agent_platform_stmt FROM @agent_run_input_ddl;
EXECUTE agent_platform_stmt;
DEALLOCATE PREPARE agent_platform_stmt;

SET @agent_run_start_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()
           AND TABLE_NAME = 'ai_agent_run' AND COLUMN_NAME = CONCAT('start_time', CHAR(96), 'start_time')),
    'ALTER TABLE ai_agent_run RENAME COLUMN `start_time``start_time` TO start_time',
    'SELECT 1');
PREPARE agent_platform_stmt FROM @agent_run_start_ddl;
EXECUTE agent_platform_stmt;
DEALLOCATE PREPARE agent_platform_stmt;
