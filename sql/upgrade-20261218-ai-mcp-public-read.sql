-- 6D+ GitHub 公开仓库免审批资格。无参数，完成 6D 后在目标库执行，需要 ALTER 权限。
-- 仅增加可空的已核验仓库编号。存量服务保持关闭，重复执行不覆盖租户选择。
SET @mcp_public_read_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='public_repository_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN public_repository_id BIGINT DEFAULT NULL COMMENT ''已核验的 GitHub 公开仓库编号，空值禁止免审批''');
PREPARE mcp_public_read_stmt FROM @mcp_public_read_ddl;
EXECUTE mcp_public_read_stmt;
DEALLOCATE PREPARE mcp_public_read_stmt;
