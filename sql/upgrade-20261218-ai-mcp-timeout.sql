-- MCP 服务整轮超时及调用诊断。无参数，完成 6C 后执行，需要 ALTER 权限。
-- 只增加两个可空列，旧服务自动使用默认时限，重复执行保留自定义设置和历史审计。
SET @mcp_timeout_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='timeout_seconds'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN timeout_seconds INT DEFAULT NULL COMMENT ''整轮调用时限（秒），空值跟随服务默认值''');
PREPARE mcp_timeout_stmt FROM @mcp_timeout_ddl;
EXECUTE mcp_timeout_stmt;
DEALLOCATE PREPARE mcp_timeout_stmt;

SET @mcp_timeout_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='timeout_detail'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN timeout_detail VARCHAR(128) DEFAULT NULL COMMENT ''本地生成的超时阶段与时限，不含报文''');
PREPARE mcp_timeout_stmt FROM @mcp_timeout_ddl;
EXECUTE mcp_timeout_stmt;
DEALLOCATE PREPARE mcp_timeout_stmt;
