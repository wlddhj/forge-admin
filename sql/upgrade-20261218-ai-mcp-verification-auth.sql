-- 6D++ MCP 仓库认证核验。无参数，完成 6D+ 后在目标库执行，需要 ALTER 权限。
-- 只新增逐服务复用令牌的许可开关。旧服务继续匿名，重复执行保留既有授权。
SET @mcp_verification_auth_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_service' AND COLUMN_NAME='is_verification_authenticated'), 'SELECT 1',
    'ALTER TABLE ai_mcp_service ADD COLUMN is_verification_authenticated TINYINT NOT NULL DEFAULT 0 COMMENT ''允许向受信仓库核验接口发送服务令牌，0 匿名，1 认证''');
PREPARE mcp_verification_auth_stmt FROM @mcp_verification_auth_ddl;
EXECUTE mcp_verification_auth_stmt;
DEALLOCATE PREPARE mcp_verification_auth_stmt;
