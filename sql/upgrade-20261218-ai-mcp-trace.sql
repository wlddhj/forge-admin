-- 6E MCP 调用追踪。无参数，完成 6D++ 后在目标库执行，需要 ALTER 权限。
-- 仅扩展调用审计。旧记录保持空值，不根据用户和时间补猜运行，重复执行保留已有追踪。
SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='run_id'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN run_id BIGINT DEFAULT NULL COMMENT ''独立 Agent 运行编号，其他来源及历史记录为空''');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;

SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND COLUMN_NAME='trace_json'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD COLUMN trace_json TEXT COMMENT ''本地阶段耗时与执行标志，不含报文、地址或凭据''');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;

SET @mcp_trace_ddl = IF(EXISTS (SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='ai_mcp_call' AND INDEX_NAME='idx_mcp_run'), 'SELECT 1',
    'ALTER TABLE ai_mcp_call ADD INDEX idx_mcp_run (tenant_id, deleted, run_id, id)');
PREPARE mcp_trace_stmt FROM @mcp_trace_ddl;
EXECUTE mcp_trace_stmt;
DEALLOCATE PREPARE mcp_trace_stmt;
