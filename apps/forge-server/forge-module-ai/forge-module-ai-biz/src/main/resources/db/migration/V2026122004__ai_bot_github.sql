-- 7B-2 GitHub 项目巡检。无参数，仅在已完成 7B-1 的业务库执行，先升级数据库再部署全部节点。
-- 给岗位和执行尝试增加可空的服务身份快照，MCP 调用按尝试编号追溯。旧岗位不绑定身份，不启用周期。

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot' AND COLUMN_NAME='identity_id'), 'SELECT 1',
    'ALTER TABLE ai_bot ADD COLUMN identity_id BIGINT DEFAULT NULL COMMENT ''执行服务身份编号，流程巡检为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot' AND COLUMN_NAME='identity_revision'), 'SELECT 1',
    'ALTER TABLE ai_bot ADD COLUMN identity_revision INT DEFAULT NULL COMMENT ''已确认的服务身份版本''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot_execution' AND COLUMN_NAME='identity_id'), 'SELECT 1',
    'ALTER TABLE ai_bot_execution ADD COLUMN identity_id BIGINT DEFAULT NULL COMMENT ''执行服务身份编号，流程巡检为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_bot_execution' AND COLUMN_NAME='identity_revision'), 'SELECT 1',
    'ALTER TABLE ai_bot_execution ADD COLUMN identity_revision INT DEFAULT NULL COMMENT ''已确认的服务身份版本''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='bot_execution_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN bot_execution_id BIGINT DEFAULT NULL COMMENT ''对应的 BOT 巡检尝试，人工验证为空''');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;

-- 同一租户、同一尝试、同一工具至多调用一次。非巡检调用的尝试编号为空，保留原有请求编号去重规则。
SET @github_bot_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='uk_mcp_bot_attempt'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD UNIQUE INDEX uk_mcp_bot_attempt (tenant_id, bot_execution_id, remote_tool)');
PREPARE github_bot_stmt FROM @github_bot_ddl;
EXECUTE github_bot_stmt;
DEALLOCATE PREPARE github_bot_stmt;
